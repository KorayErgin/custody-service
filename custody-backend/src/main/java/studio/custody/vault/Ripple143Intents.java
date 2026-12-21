package studio.custody.vault;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.core.StreamReadFeature;
import java.net.*;
import java.net.http.*;
import java.io.ByteArrayOutputStream;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;

/** Explicitly installed per trusted connector. No execution, voting, retry or key custody. */
public final class Ripple143Intents implements PolicyIntentPort {
    public record Author(UUID domainId, UUID id) {
        public Author {Objects.requireNonNull(domainId);Objects.requireNonNull(id);}
    }
    public enum Authentication {USER_SIGNED,SYSTEM_SIGNED}
    public record Route(Vault143.Binding binding, Vault143.KeyStrategy strategy, Vault143.LockStatus lock,
                        Vault143.FeePriority priority, Authentication authentication, Author author) {
        public Route {
            Objects.requireNonNull(binding);Objects.requireNonNull(authentication);
            if((authentication==Authentication.USER_SIGNED)!=(author!=null))throw new IllegalArgumentException();
        }
    }
    public interface Institution {
        Ripple143PolicyReader.TrustedReads recoveryReads();
        Route resolve(VaultPort.Command command);
        String bearer(Route route);
        // TODO institution: implement the Vault signing protocol using the approved signer.
        byte[] signProposal(Route route, byte[] request);
        boolean verifyResponse(Route route, UUID requestId, HttpHeaders headers, byte[] body);
    }
    private static final ObjectMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final Institution institution;
    private final Clock clock;
    private final HttpClient client;
    private final URI endpoint;
    public Ripple143Intents(URI origin, SSLContext tls, Institution institution, Clock clock){
        if(!"https".equals(origin.getScheme()) || origin.getHost()==null || origin.getRawUserInfo()!=null
            || origin.getRawQuery()!=null || origin.getFragment()!=null || !Set.of("","/").contains(origin.getRawPath()))
            throw new IllegalArgumentException("HTTPS origin required");
        this.endpoint=origin.resolve("/v1/intents");
        this.institution=Objects.requireNonNull(institution);
        this.clock=Objects.requireNonNull(clock);
        client=HttpClient.newBuilder().sslContext(Objects.requireNonNull(tls)).proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
    }
    public static UUID key(VaultPort.Command c){
        if(!c.id().matches("[a-f0-9]{32}"))throw new IllegalArgumentException();
        return UUID.fromString(c.id().replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})","$1-$2-$3-$4-$5"));
    }
    byte[] envelope(VaultPort.Command c, Route route) throws Exception {
        var raw=JSON.readTree(c.payload());
        var b=route.binding();
        long now=clock.instant().getEpochSecond();
        if(!raw.path("created").isIntegralNumber() || !raw.path("created").canConvertToLong()
            || !"RIPPLE_POLICY".equals(raw.path("approvalSource").asText()))throw new IllegalArgumentException();
        long created=raw.get("created").longValue();
        if(created>now || created<=now-900)throw new IllegalArgumentException();
        Object payload=raw.has("amount")?Vault143.order(c,b,route.priority()):Vault143.account(c,b,route.strategy(),route.lock());
        var body=JSON.createObjectNode();
        boolean user=route.authentication()==Authentication.USER_SIGNED;
        var proposal=body.putObject("request").put("type",user?"Propose":"SystemSigned")
            .put("targetDomainId",b.domain().toString()).put("id",key(c).toString())
            .put("expiryAt",Instant.ofEpochSecond(created+900).toString());
        proposal.set("payload",JSON.valueToTree(payload));
        proposal.putObject("customProperties");
        if(user){
            proposal.set("author",JSON.valueToTree(route.author()));
            byte[] sig=institution.signProposal(route,JSON.writeValueAsBytes(proposal));
            if(sig==null || sig.length==0)throw new IllegalStateException();
            body.put("signature",Base64.getEncoder().encodeToString(sig));
        }
        return JSON.writeValueAsBytes(body);
    }
    @Override public UUID domain(VaultPort.Command c){return institution.resolve(c).binding().domain();}

    private Route checkedRoute(VaultPort.Command c, UUID expected){
        var route=Objects.requireNonNull(institution.resolve(c));
        if(!route.binding().domain().equals(expected))throw new IllegalStateException("INTENT_UNCONFIRMED");
        return route;
    }

    @Override public Recovery lookup(VaultPort.Command c, UUID expected, UUID requestId){
        var route=checkedRoute(c,expected);
        if(!key(c).equals(requestId))throw new IllegalArgumentException();
        var reads=institution.recoveryReads();
        var binding=new Ripple143PolicyReader.Binding(expected,requestId,Set.of(expected));
        String base="/v1/domains/"+expected;
        var request=reads.verifiedGet(binding,base+"/requests/"+requestId);
        var ref=request.path("intent");
        if(!requestId.toString().equals(request.path("id").textValue()))throw new Conflict();
        if(!"Succeeded".equals(request.path("status").textValue()))throw new IllegalStateException("INTENT_UNKNOWN");
        if(!expected.toString().equals(ref.path("domainId").textValue()))throw new Conflict();
        UUID intent=Ripple143PolicyReader.id(ref.path("id"));
        var envelope=reads.verifiedGet(binding,base+"/intents/"+intent);
        try{
            var details=Ripple143PolicyReader.trusted(envelope,intent).path("details");
            var raw=JSON.readTree(c.payload());
            var b=route.binding();
            Object payload=raw.has("amount")?Vault143.order(c,b,route.priority()):Vault143.account(c,b,route.strategy(),route.lock());
            if(!expected.toString().equals(details.path("targetDomainId").textValue())
                || !JSON.readTree(JSON.writeValueAsBytes(payload)).equals(details.path("payload")))
                throw new IllegalArgumentException();
            return new Recovery(c,expected,requestId,intent);
        }catch(Exception invalid){throw new Conflict();}
    }

    @Override public Receipt initiate(VaultPort.Command c,UUID expectedDomain){
        try {
            var route=checkedRoute(c,expectedDomain);
            UUID id=key(c);
            byte[] bytes=envelope(c,route);
            String token=institution.bearer(route);
            if(token==null || !token.matches("[A-Za-z0-9._~-]{1,16384}"))throw new IllegalStateException();
            var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
                .header("Authorization","Bearer "+token).header("requestId",id.toString())
                .header("Content-Type","application/json").header("Accept","application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
            var out=new ByteArrayOutputStream();
            var response=client.sendAsync(request,HttpResponse.BodyHandlers.ofByteArrayConsumer(part->part.ifPresent(chunk->{
                if(chunk.length>65536-out.size())throw new IllegalStateException();
                out.writeBytes(chunk);
            }))).orTimeout(5,TimeUnit.SECONDS).join();
            if(response.statusCode()!=202)throw new IllegalStateException();
            return verifyAccepted(c,route,id,response.headers(),out.toByteArray());
        }catch(Conflict conflict){throw conflict;}
        catch(Exception unavailable){throw new IllegalStateException("INTENT_UNKNOWN");}
    }
    Receipt verifyAccepted(VaultPort.Command c,Route route,UUID id,HttpHeaders h,byte[] body){
        try{
            if(h.allValues("requestId").size()!=1
                || !id.toString().equalsIgnoreCase(h.firstValue("requestId").orElse(""))
                || h.allValues("Content-Type").size()!=1 || h.firstValue("Content-Encoding").isPresent()
                || !h.firstValue("Content-Type").orElse("").matches("(?i)application/json(;.*)?")
                || !institution.verifyResponse(route,id,h,body))throw new IllegalStateException();
            var result=new Receipt(c,route.binding().domain(),202,id,JSON.readTree(body).toString());
            result.verifiedRequest();
            return result;
        }catch(Exception invalid){throw new Conflict();}
    }
}
