package studio.custody.bff;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;

class GatewayTest {
    static final String HOST="127.0.0.1:18180", ORIGIN="http://"+HOST;
    static final String KEY="a".repeat(32),SECRET="c".repeat(64);
    static final String ASSET="/bff/operations/asset-intents", OVERVIEW="/bff/operations/overview";
    static final String BODY="{ \"network\": \"bitcoin\", \"asset\":\"BTC\",\"mode\":\"cold\",\"action\":\"ADD\" }";
    Gateway gateway;
    HttpServer backend;
    URI base;
    AtomicInteger count=new AtomicInteger();
    AtomicReference<String> request=new AtomicReference<>();
    int code=200;
    String reply="{\"state\":\"PENDING\"}";

    @BeforeEach void setup() throws Exception {
        backend=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        backend.createContext("/",exchange->{
            try(exchange){
                count.incrementAndGet();
                var h=exchange.getRequestHeaders();
                request.set(String.join("|",exchange.getRequestMethod(),exchange.getRequestURI().getPath(),
                    h.getFirst("Authorization"),h.getFirst("X-Signature"),h.getFirst("Idempotency-Key"),
                    h.getFirst("Cookie"),new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));
                byte[] bytes=reply.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.getResponseHeaders().set("Set-Cookie","private=secret");
                exchange.sendResponseHeaders(code,bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        backend.start();
        base=URI.create("http://127.0.0.1:"+backend.getAddress().getPort());
        gateway=new Gateway(base,"",true,BffApplication.demoSigner(SECRET));
    }
    @AfterEach void close(){backend.stop(0);}
    MockHttpServletRequest post(String path,String body){
        var r=new MockHttpServletRequest("POST",path);
        r.addHeader("Host",HOST);r.addHeader("Origin",ORIGIN);r.addHeader("Idempotency-Key",KEY);
        r.setContentType("application/json");r.setContent(body.getBytes(StandardCharsets.UTF_8));
        return r;
    }
    MockHttpServletResponse call(MockHttpServletRequest req,int expected) throws Exception{
        var res=new MockHttpServletResponse();
        gateway.doFilter(req,res,(r,s)->fail("unexpected static delegation"));
        assertEquals(expected,res.getStatus(),res.getContentAsString());
        assertEquals("no-store",res.getHeader("Cache-Control"));
        assertNull(res.getHeader("Set-Cookie"));
        assertNull(res.getHeader("Access-Control-Allow-Origin"));
        return res;
    }
    @Test void signedBytesAndKeyStayStableOnExplicitReplay() throws Exception{
        var first=call(post(ASSET,BODY),200);
        var signed=request.get();
        assertEquals("POST|/v1/operations/asset-intents|Bearer "+SECRET+".atlas.maker|atlas.maker.3043b414f89e1ad1838f2dc9336b51b0ba9363b8b47a435503d113d1d6ca4861|"+KEY+"|null|"+BODY,signed);
        assertEquals(first.getContentAsString(),call(post(ASSET,BODY),200).getContentAsString());
        assertEquals(signed,request.get());
        assertEquals(2,count.get());
    }
    @Test void riskRoutesAndNoBrowserIdentity() throws Exception{
        var get=new MockHttpServletRequest("GET",OVERVIEW);
        get.addHeader("Host",HOST); get.addHeader("Cookie","firm=untrusted");
        call(get,200);
        assertEquals("GET|/v1/operations/overview|Bearer "+SECRET+".atlas.risk|null|null|null|",request.get());
        for(String path:List.of("/bff/alerts/"+KEY+"/ack","/bff/reconciliations/"+KEY)){
            call(post(path,path.endsWith("/ack")?"{}":"{\"digest\":\""+SECRET+"\"}"),200);
            assertTrue(request.get().startsWith("POST|/v1"+path.substring(4)+"|Bearer "+SECRET+".atlas.risk|"));
        }
    }
    @Test void deniesInvalidInputsWithoutContactingBackend() throws Exception{
        var r=post(ASSET,BODY);r.removeHeader("Origin");call(r,403);
        r=post(ASSET,BODY);r.addHeader("Authorization","Bearer browser");call(r,400);
        r=post(ASSET,BODY);r.addHeader("Idempotency-Key",KEY);call(r,400);
        r=post(ASSET,BODY);r.setContentType("text/plain");call(r,415);
        r=post(ASSET,BODY);r.setQueryString("firm=other");call(r,404);
        r=post(ASSET,BODY);r.removeHeader("Host");r.addHeader("Host","example.invalid");call(r,403);
        call(post(ASSET,"{\"firm\":1,\"firm\":2}"),400);
        call(post(ASSET,"{}{}"),400);
        call(post(ASSET,BODY.replace("}",",\"firm\":\"another\"}")),400);
        call(post(ASSET,"x".repeat(4097)),413);
        call(post("/bff/transfers","{}"),404);
        call(post("/bff/operations/asset-intents/"+KEY+"/decisions","{}"),404);
        assertEquals(0,count.get());
    }
    @Test void preservesKnownErrorsButRedactsDiagnosticsAndNeverResubmits() throws Exception {
        code=409;reply="{\"error\":\"ASSET_IN_USE\",\"blocking\":true,\"detail\":\"secret\"}";
        var conflict=call(post(ASSET,BODY),409).getContentAsString();
        assertTrue(conflict.contains("ASSET_IN_USE"));assertFalse(conflict.contains("secret"));
        code=500;
        String partial=call(post(ASSET,BODY),502).getContentAsString();
        assertFalse(partial.contains("secret"));assertTrue(partial.contains("BFF_RESULT_UNKNOWN"));
        assertEquals(2,count.get());
        code=200; reply="{\"data\":\""+"x".repeat(2097152)+"\"}";
        call(post(ASSET,BODY),502);
        assertEquals(3,count.get());
    }
    @Test void noImplicitProductionIdentity() throws Exception {
        gateway=new Gateway(null,"",false,null);
        call(post(ASSET,BODY),503);
        gateway=new Gateway(base,ORIGIN,false,(session,role,method,path,key,body)->null);
        call(post(ASSET,BODY),401);
        var req=post(ASSET,BODY);
        req.setCookies(new jakarta.servlet.http.Cookie("__Host-custody",KEY));
        call(req,403);
        assertEquals(0,count.get());
        assertThrows(IllegalArgumentException.class,()->BffApplication.httpsOrigin("http://local"));
        assertThrows(IllegalStateException.class,()->BffApplication.demoSigner(""));
    }

    @Test void deskReadBoundariesAndDemoIsolation() throws Exception{
        for(String suffix:List.of("desk","receipts/"+KEY,"policy/"+KEY,"history/transfers/99999/_","history/wallets/1/AB_-3.4")){
            var get=new MockHttpServletRequest("GET","/bff/operations/"+suffix);
            get.addHeader("Host",HOST);get.addHeader("X-Demo-Platform","orion");
            call(get,200);
            assertTrue(request.get().contains(".orion.risk|"));
        }
        for(String suffix:List.of("history/events/100000/_","history/unknown/0/_","history/alerts/1/..","history/events/1/%2F","receipts/a","policy/atlas"))
            assertNull(Gateway.role("GET","/bff/operations/"+suffix));
        var bad=post("/bff/freeze","{}");bad.addHeader("X-Demo-Platform","third");call(bad,403);
        bad=post("/bff/freeze","{}");bad.addHeader("X-Demo-Platform","atlas");bad.addHeader("X-Demo-Platform","orion");call(bad,400);
        assertEquals(5,count.get());
    }
    @Test void decisionsRequireIndependentCheckerAndSignedChallenge() throws Exception{
        String body="{\"digest\":\""+SECRET+"\",\"decision\":\"approve\"}";
        for(String kind:List.of("operations/asset-intents","transfers")){
            var blocked=post("/bff/"+kind+"/"+KEY+"/decisions",body);
            blocked.addHeader("X-Demo-Checker","1");
            call(blocked,404);
        }
        for(String kind:List.of("unfreeze-requests","operations/changes")){
            String path="/bff/"+kind+"/"+KEY+"/decisions";
            call(post(path,body),403);
            var invalid=post(path,body.replace("approve","skip"));invalid.addHeader("X-Demo-Checker","1");call(invalid,400);
            for(String id:List.of("1","2")){
                var r=post(path,body);r.addHeader("X-Demo-Checker",id);
                call(r,200);
                assertTrue(request.get().contains(".atlas.checker"+id+"."));
                assertTrue(request.get().contains("|atlas.checker"+id+"."));
            }
        }
        assertEquals(4,count.get());
    }
    @Test void productionDeniesDemoOverridesAndReauthorizesOnReplay() throws Exception{
        AtomicInteger attempts=new AtomicInteger();
        gateway=new Gateway(base,ORIGIN,false,(session,role,method,path,key,body)->{
            assertEquals("risk",role);
            return attempts.incrementAndGet()==1?new SessionSigner.Proof("credential","signature","atlas"):null;
        });
        for(String override:List.of("X-Demo-Platform","X-Demo-Checker")){
            var forged=post("/bff/freeze","{}");forged.addHeader(override,"1");call(forged,403);
        }
        for(int expected:List.of(200,403)){
            var r=post("/bff/freeze","{}");r.setCookies(new jakarta.servlet.http.Cookie("__Host-custody",KEY));
            r.addHeader("X-Expected-Platform","atlas");call(r,expected);
        }
        assertEquals(1,count.get());
        assertEquals(2,attempts.get());
    }
    @Test void controlsRequireExactFieldsAndMaskCommands() throws Exception{
        reply="{\"id\":\""+KEY+"\",\"payload\":\"sensitive\"}";
        var commands=Map.of(
            "/bff/freeze","{}",
            "/bff/unfreeze-requests","{}",
            "/bff/wallets","{\"network\":\"bitcoin\",\"mode\":\"hot\"}",
            "/bff/operations/cases/"+KEY,"{\"state\":\"OPEN\",\"note\":\"control\"}",
            "/bff/operations/stops","{\"scope\":\"MODE\",\"target\":\"hot\",\"reason\":\"control\"}",
            "/bff/operations/changes","{\"kind\":\"DAILY_LIMIT\",\"target\":\"bitcoin\",\"value\":\"1\",\"reason\":\"control\"}");
        for(var item:commands.entrySet()){
            assertFalse(call(post(item.getKey(),item.getValue()),200).getContentAsString().contains("sensitive"));
            assertTrue(request.get().contains(item.getKey().endsWith("wallets")?".atlas.maker|":".atlas.risk|"));
            call(post(item.getKey(),"{\"firm\":\"override\"}"),400);
        }
        assertEquals(commands.size(),count.get());
    }

    @Test void platformSwitchBlocksWritesAndBoundReadsBeforeNetwork() throws Exception{
        gateway=new Gateway(base,ORIGIN,false,(session,role,method,path,key,body)->
            new SessionSigner.Proof("credential","signature","orion"));
        for(String path:List.of("/bff/freeze","/bff/operations/receipts/"+KEY,"/bff/operations/policy/"+KEY)){
            for(String expect:List.of("","atlas","duplicate","orion")){
                var r=path.endsWith("freeze")?post(path,"{}"):new MockHttpServletRequest("GET",path);
                r.setCookies(new jakarta.servlet.http.Cookie("__Host-custody",KEY));
                if(expect.equals("duplicate")){
                    r.addHeader("X-Expected-Platform","orion");
                    r.addHeader("X-Expected-Platform","orion");
                }else if(!expect.isEmpty())r.addHeader("X-Expected-Platform",expect);
                int before=count.get();
                call(r,expect.equals("orion")?200:expect.equals("duplicate")?400:403);
                assertEquals(before+(expect.equals("orion")?1:0),count.get());
            }
        }
    }
    @Test void bookCheckIsRiskBoundAndRedacted() throws Exception{
        reply="{\"wallet\":\""+KEY+"\",\"enabled\":false,\"current\":false,\"payload\":\"private\"}";
        var path="/bff/wallets/"+KEY+"/reconciliation";
        var r=post(path,"{}");r.addHeader("X-Expected-Platform","Atlas Trading");
        var body=call(r,200).getContentAsString();
        assertTrue(request.get().contains(".atlas.risk|"));assertTrue(body.contains(KEY));assertFalse(body.contains("private"));
        r=post(path,"{}");r.addHeader("X-Expected-Platform","orion");call(r,403);
        call(post(path,"{\"firm\":\"orion\"}"),400);assertEquals(1,count.get());
    }

    @Test void sessionScopedMakerViews() throws Exception {
        gateway=new Gateway(base,ORIGIN,false,new SessionSigner(){
            public String readRole(String session){return "maker";}
            public Proof authorize(String s,String role,String m,String path,String k,byte[] b){
                return "maker".equals(role)?new Proof("credential",null,"atlas"):null;
            }
        });
        reply="{\"role\":\"maker\",\"platform\":\"atlas\"}";
        var scopes=new ArrayList<String>();
        for(String sid:List.of(KEY,"b".repeat(32))){
            for(String path:List.of(OVERVIEW,"/bff/operations/desk")){
                var r=new MockHttpServletRequest("GET",path);
                r.setCookies(new jakarta.servlet.http.Cookie("__Host-custody",sid));
                var value=new com.fasterxml.jackson.databind.ObjectMapper().readTree(call(r,200).getContentAsString());
                scopes.add(value.required("session_scope").asText());
            }
        }
        assertEquals(scopes.get(0),scopes.get(1));
        assertNotEquals(scopes.get(0),scopes.get(2));
        assertEquals(scopes.get(2),scopes.get(3));
    }
}
