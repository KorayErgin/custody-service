package studio.custody.bff;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpResponse.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.Flow.Subscription;
import org.springframework.web.filter.OncePerRequestFilter;

final class Gateway extends OncePerRequestFilter {
    private static final JsonMapper JSON=JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> DEMO_HOSTS=Set.of("localhost:18180","127.0.0.1:18180");
    private final URI backend;
    private final String origin;
    private final boolean demo;
    private final SessionSigner signer;
    private final HttpClient client=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER)
        .proxy(HttpClient.Builder.NO_PROXY).build();

    Gateway(URI backend,String origin,boolean demo,SessionSigner signer){
        this.backend=backend;
        this.origin=origin;
        this.demo=demo;
        this.signer=signer;
    }

    static String role(String method,String path){
        if("GET".equals(method) && (Set.of("/bff/operations/overview","/bff/operations/desk").contains(path)
            || path.matches("/bff/operations/history/(wallets|transfers|alerts|events|intents|reconciliations)/[0-9]{1,5}/[A-Za-z0-9._-]{1,64}") && !path.endsWith("/.") && !path.endsWith("/..")
            || path.matches("/bff/operations/(receipts|policy)/[a-f0-9]{32}")))return "risk";
        if(!"POST".equals(method))return null;
        if(path.matches("/bff/(unfreeze-requests|operations/changes)/[a-f0-9]{32}/decisions"))return "checker";
        if(Set.of("/bff/freeze","/bff/unfreeze-requests","/bff/operations/changes","/bff/operations/stops").contains(path)
            || path.matches("/bff/operations/cases/[a-f0-9]{32}"))return "risk";
        if(Set.of("/bff/wallets","/bff/operations/asset-intents","/bff/operations/rebalances").contains(path))return "maker";
        if(path.matches("/bff/wallets/[a-f0-9]{32}/reconciliation"))return "risk";
        if(path.matches("/bff/(alerts/[0-9a-f]{32}/ack|reconciliations/[0-9a-f]{32})"))return "risk";
        return null;
    }

    private static boolean textFields(JsonNode data,String... fields){
        return data.size()==fields.length && Arrays.stream(fields).allMatch(k->{
            var value=data.path(k);
            return value.isTextual() && !value.asText().isBlank() && (Set.of("note","reason").contains(k)
                    ? value.asText().strip().length()>=5 && value.asText().length()<=240
                    : value.asText().length()<=128)
                && value.asText().chars().noneMatch(Character::isISOControl);
        });
    }

    private static boolean validFields(String path,JsonNode data){
        if(path.equals("/bff/freeze") || path.equals("/bff/unfreeze-requests"))return data.isEmpty();
        if(path.endsWith("/decisions"))return textFields(data,"digest","decision")
            && data.get("digest").asText().matches("[a-f0-9]{64}")
            && Set.of("approve","reject").contains(data.get("decision").asText());
        if(path.equals("/bff/wallets"))return textFields(data,"network","mode")
            && data.get("network").asText().matches("[a-z][a-z0-9-]{0,31}")
            && Set.of("hot","cold").contains(data.get("mode").asText());
        if(path.startsWith("/bff/operations/cases/"))return textFields(data,"state","note");
        if(path.equals("/bff/operations/changes"))return textFields(data,"kind","target","value","reason")
            && Set.of("RELEASE","SINGLE_LIMIT","DAILY_LIMIT","MIN_RESERVE","HOT_TARGET","DENY_ADDRESS","ALLOW_ADDRESS","BLOCK_CLIENT","RESTORE_CLIENT")
                .contains(data.get("kind").textValue());
        if(path.equals("/bff/operations/stops"))return textFields(data,"scope","target","reason")
            && Set.of("NETWORK","MODE","WALLET","ASSET","WITHDRAWAL").contains(data.get("scope").textValue());
        if(path.equals("/bff/operations/rebalances"))
            return data.size()==3 && List.of("wallet","target_wallet","amount_atomic").stream().allMatch(k->data.path(k).isTextual())
              && data.get("wallet").asText().matches("[0-9a-f]{32}") && data.get("target_wallet").asText().matches("[0-9a-f]{32}")
              && data.get("amount_atomic").asText().matches("[1-9][0-9]{0,34}");
        if(path.endsWith("/ack") || path.endsWith("/reconciliation"))return data.isEmpty();
        if(path.startsWith("/bff/reconciliations/"))
            return data.size()==1 && data.path("digest").isTextual()
                    && data.path("digest").asText().matches("[a-f0-9]{64}");
        return data.size()==4 && List.of("network","asset","mode","action").stream()
            .allMatch(field->data.path(field).isTextual()) &&
            data.path("network").asText().matches("[a-z][a-z0-9-]{0,31}") &&
            data.path("asset").asText().matches("[A-Z0-9][A-Z0-9._-]{0,31}") &&
            Set.of("cold","hot").contains(data.path("mode").asText()) &&
            Set.of("ADD","REMOVE").contains(data.path("action").asText());
    }

    private static String session(HttpServletRequest req){
        String id=null;
        if(req.getCookies()!=null)for(Cookie c:req.getCookies()){
            if(!"__Host-custody".equals(c.getName()))continue;
            if(id!=null || !c.getValue().matches("[A-Za-z0-9_-]{32,256}"))return null;
            id=c.getValue();
        }
        return id;
    }

    private static void fail(HttpServletResponse res,int status,String reason) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json");
        res.getOutputStream().write(JSON.writeValueAsBytes(Map.of("error",reason,"blocking",true,
            "retryable",false,"scope","REQUEST","action",reason.equals("BFF_RESULT_UNKNOWN")?"RECONCILE":"REVIEW")));
    }

    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
            throws ServletException,IOException {
        res.setHeader("Cache-Control","no-store");
        res.setHeader("Content-Security-Policy","default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self'; img-src 'self' data:; connect-src 'self'; base-uri 'none'; object-src 'none'; frame-ancestors 'none'; form-action 'none'");
        res.setHeader("X-Content-Type-Options","nosniff");
        res.setHeader("Referrer-Policy","no-referrer");
        res.setHeader("Cross-Origin-Resource-Policy","same-origin");
        String host=req.getHeader("Host"), path=req.getRequestURI(), method=req.getMethod();
        if(demo && (host==null || !DEMO_HOSTS.contains(host))){fail(res,403,"BFF_HOST");return;}
        if(("GET".equals(method)||"HEAD".equals(method)) &&
                (path.equals("/") || path.matches("/(?:[a-zA-Z0-9_-]+/)*(?:index[.]html|[a-zA-Z0-9_.-]+[.](?:js|css|svg|woff2|png|ico))"))){
            chain.doFilter(req,res); return;
        }
        String role=role(method,path);
        if(role==null || req.getQueryString()!=null){fail(res,404,"NOT_FOUND");return;}
        String platform=req.getHeader("X-Demo-Platform"), checker=req.getHeader("X-Demo-Checker");
        if(!demo && (platform!=null || checker!=null)){fail(res,403,"BFF_ACCESS");return;}
        if(signer==null){fail(res,503,"BFF_UNCONFIGURED");return;}
        boolean post="POST".equals(method);
        String expected=demo?"http://"+host:origin;
        if((post || req.getHeader("Origin")!=null) && !expected.equals(req.getHeader("Origin"))
                || req.getHeader("Sec-Fetch-Site")!=null && !"same-origin".equals(req.getHeader("Sec-Fetch-Site"))){
            fail(res,403,"BFF_ORIGIN");return;
        }
        for(String name:List.of("Origin","Idempotency-Key","Content-Type","Content-Length","X-Demo-Platform","X-Demo-Checker","X-Expected-Platform")){
            if(Collections.list(req.getHeaders(name)).size()>1){fail(res,400,"AMBIGUOUS_HEADERS");return;}
        }
        if(req.getHeader("Authorization")!=null || req.getHeader("X-Signature")!=null){
            fail(res,400,"BFF_CLIENT_CREDENTIALS");return;
        }
        String sid=demo?Objects.requireNonNullElse(platform,"atlas"):session(req);
        if(demo){
            if(!Set.of("atlas","orion").contains(sid) || (checker!=null && !Set.of("1","2").contains(checker))
                || ("checker".equals(role) && checker==null)){fail(res,403,"BFF_ACCESS");return;}
            if("checker".equals(role))sid+="."+checker;
        }
        if(!demo && sid==null){fail(res,401,"BFF_SESSION");return;}
        byte[] body=new byte[0];
        String key=post?req.getHeader("Idempotency-Key"):"";
        if(post){
            if(key==null || !key.matches("[0-9a-f]{32}")){fail(res,400,"INVALID_KEY");return;}
            if(req.getContentType()==null || !req.getContentType().matches("(?i)application/json(?:; *charset=UTF-8)?")
                    || req.getHeader("Content-Encoding")!=null){fail(res,415,"JSON_ONLY");return;}
            if(req.getContentLengthLong()>4096){fail(res,413,"INVALID_LENGTH");return;}
            body=req.getInputStream().readNBytes(4097);
            if(body.length>4096){fail(res,413,"INVALID_LENGTH");return;}
            try{
                var json=JSON.readTree(body);
                if(json==null || !json.isObject()){fail(res,400,"INVALID_JSON");return;}
                if(!validFields(path,json)){fail(res,400,"FIELDS");return;}
            }catch(IOException invalid){fail(res,400,"INVALID_JSON");return;}
        }
        String target="/v1"+path.substring(4);
        HttpResponse<byte[]> response;
        byte[] safeBody;
        try {
            if(!demo && !post && (path.equals("/bff/operations/overview") || path.equals("/bff/operations/desk")
                    || path.startsWith("/bff/operations/receipts/"))){
                role=signer.readRole(sid);
                if(role==null || !Set.of("maker","checker","risk").contains(role)){fail(res,403,"BFF_ACCESS");return;}
            }
            var proof=signer.authorize(sid,role,method,target,key,body.clone());
            if(proof==null){fail(res,403,"BFF_ACCESS");return;}
            String expectedFirm=req.getHeader("X-Expected-Platform");
            boolean bound=post || path.startsWith("/bff/operations/receipts/") || path.startsWith("/bff/operations/policy/");
            String actual=demo && "atlas".equals(proof.firm())?"Atlas Trading":proof.firm();
            if(actual==null || actual.isBlank() || (!demo && !actual.matches("[A-Za-z0-9][A-Za-z0-9_:.@-]{0,127}"))
                || (expectedFirm!=null || (bound && !demo)) && !actual.equals(expectedFirm)){
                fail(res,403,"BFF_PLATFORM_CHANGED");return;
            }
            if(proof.token()==null || proof.token().isBlank() || (post && (proof.signature()==null || proof.signature().isBlank()))){
                fail(res,503,"BFF_UNCONFIGURED");return;
            }
            var call=HttpRequest.newBuilder(backend.resolve(target)).timeout(Duration.ofSeconds(7))
                .header("Authorization","Bearer "+proof.token()).header("Accept","application/json");
            if(post)call.POST(HttpRequest.BodyPublishers.ofByteArray(body)).header("Content-Type","application/json")
                .header("X-Signature",proof.signature()).header("Idempotency-Key",key);
            response=client.sendAsync(call.build(),info->new LimitedBody()).orTimeout(8,TimeUnit.SECONDS).join();
            int status=response.statusCode();
            if((status!=200 && (status<400 || status>499)) ||
                !response.headers().firstValue("Content-Type").orElse("").matches("(?i)application/json(?:;.*)?"))
                throw new IOException();
            JsonNode result=JSON.readTree(response.body());
            if(result==null || !result.isObject())throw new IOException();
            if(status!=200){
                if(!result.path("error").asText().matches("[A-Z_]{1,80}"))throw new IOException();
                var clean=JSON.createObjectNode().put("error",result.path("error").asText());
                for(var field:List.of("blocking","retryable"))if(result.path(field).isBoolean())clean.set(field,result.get(field));
                for(var field:List.of("scope","action"))if(result.path(field).asText().matches("[A-Z_]{1,80}"))clean.set(field,result.get(field));
                res.setStatus(status);res.setContentType("application/json");
                res.getOutputStream().write(JSON.writeValueAsBytes(clean));return;
            }
            // Never forward raw signing command payloads from a write.
            if(post){
                var clean=JSON.createObjectNode();
                for(String field:List.of("id","state","digest","acknowledged","queued","frozen","approvals","expires_at","created","applied","request_id")){
                    if(result.hasNonNull(field) && result.get(field).isValueNode())clean.set(field,result.get(field));
                }
                if(path.endsWith("/reconciliation")){
                    String wallet=result.path("wallet").asText("");
                    if(!path.equals("/bff/wallets/"+wallet+"/reconciliation"))throw new IOException();
                    clean.put("id",wallet);
                    for(String name:List.of("current","enabled"))if(result.path(name).isBoolean())clean.set(name,result.get(name));
                }
                if(clean.isEmpty())throw new IOException();
                safeBody=JSON.writeValueAsBytes(clean);
            }else if(path.equals("/bff/operations/overview") || path.equals("/bff/operations/desk")){
                if(!demo && (!role.equals(result.path("role").asText()) || !actual.equals(result.path("platform").asText())))
                    throw new IOException();
                try{
                    var scope=java.security.MessageDigest.getInstance("SHA-256").digest(
                        JSON.writeValueAsBytes(List.of("custody-ui-session",sid,actual,role)));
                    ((com.fasterxml.jackson.databind.node.ObjectNode)result).put("session_scope",HexFormat.of().formatHex(scope));
                }catch(java.security.NoSuchAlgorithmException unavailable){throw new IOException(unavailable);}
                safeBody=JSON.writeValueAsBytes(result);
            }else safeBody=response.body();
        }catch(RuntimeException|IOException unavailable){
            if(!res.isCommitted())fail(res,502,post?"BFF_RESULT_UNKNOWN":"BFF_UNAVAILABLE");
            return;
        }
        res.setContentType("application/json");
        res.getOutputStream().write(safeBody);
    }

    private static final class LimitedBody implements BodySubscriber<byte[]> {
        private final BodySubscriber<byte[]> delegate=BodySubscribers.ofByteArray();
        private Subscription subscription;
        private long remaining=2*1024*1024;
        public CompletionStage<byte[]> getBody(){return delegate.getBody();}
        public void onSubscribe(Subscription s){subscription=s;delegate.onSubscribe(s);}
        public void onNext(List<ByteBuffer> chunks){
            for(var buf:chunks)if((remaining-=buf.remaining())<0){
                subscription.cancel();delegate.onError(new IOException("Response limit"));return;
            }
            delegate.onNext(chunks);
        }
        public void onComplete(){delegate.onComplete();}
        public void onError(Throwable t){delegate.onError(t);}
    }
}
