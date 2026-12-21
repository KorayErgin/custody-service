package studio.custody.vault;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.ByteArrayOutputStream;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import static studio.custody.vault.Ripple143PolicyReader.*;

/** Read-only on-prem adapter. Institution supplies verified mapping, credentials and pinned signature verifier. */
public final class PolicyTransport implements TrustedReads {
    public interface Trust {
        Binding resolve(VaultPort.Command command);
        String bearer(Binding binding);
        boolean verified(Binding binding,String path,byte[] rawBody);
    }
    private static final JsonMapper JSON=JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final int MAX=1024*1024;
    private final URI origin;
    private final Trust trust;
    private final HttpClient client;
    public PolicyTransport(URI origin, SSLContext tls, Trust trust){
        if(!"https".equals(origin.getScheme()) || origin.getHost()==null || origin.getRawUserInfo()!=null ||
            origin.getRawQuery()!=null || origin.getFragment()!=null || !Set.of("","/").contains(origin.getRawPath()))
            throw new IllegalArgumentException("HTTPS origin required");
        this.origin=origin;
        this.trust=Objects.requireNonNull(trust);
        client=HttpClient.newBuilder().sslContext(Objects.requireNonNull(tls)).proxy(HttpClient.Builder.NO_PROXY)
            .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(1)).build();
    }
    @Override public Binding binding(VaultPort.Command c){return trust.resolve(c);}
    static boolean permitted(Binding b,String path){
        var parts=path.split("/",-1);
        if(parts.length<6 || parts.length>7 || !parts[0].isEmpty() || !"v1".equals(parts[1]) ||
            !"domains".equals(parts[2]) || !parts[5].matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))return false;
        if(parts.length==7 && !("intents".equals(parts[4]) && "remaining-users".equals(parts[6])))return false;
        if("policies".equals(parts[4]))return b.permittedDomains().stream().anyMatch(d->d.toString().equals(parts[3]));
        return b.domain().toString().equals(parts[3]) && ("intents".equals(parts[4]) ||
            ("requests".equals(parts[4]) && b.request().toString().equals(parts[5])));
    }
    @Override public JsonNode verifiedGet(Binding b,String path){
        if(!permitted(b,path))throw new IllegalArgumentException("Invalid Policy resource");
        try{
            String credential=trust.bearer(b);
            if(credential==null || !credential.matches("[A-Za-z0-9._~-]{1,16384}"))throw new IllegalStateException();
            var request=HttpRequest.newBuilder(origin.resolve(path)).timeout(Duration.ofSeconds(2))
                .header("Authorization","Bearer "+credential).header("Accept","application/json")
                .header("Cache-Control","no-store, no-cache").GET().build();
            var bytes=new ByteArrayOutputStream();
            var call=client.sendAsync(request,HttpResponse.BodyHandlers.ofByteArrayConsumer(chunk->chunk.ifPresent(value->{
                if(value.length>MAX-bytes.size())throw new IllegalStateException();
                bytes.writeBytes(value);
            })));
            var response=call.orTimeout(2,TimeUnit.SECONDS).join();
            var h=response.headers();
            if(response.statusCode()!=200 || h.allValues("Content-Type").size()!=1 ||
                !h.firstValue("Content-Type").orElse("").matches("(?i)application/json(;.*)?") ||
                h.firstValue("Content-Encoding").isPresent() || h.firstValueAsLong("Age").orElse(0)!=0)
                throw new IllegalStateException();
            byte[] body=bytes.toByteArray();
            if(!trust.verified(b,path,body.clone()))throw new IllegalStateException();
            return JSON.readTree(body);
        }catch(Exception unavailable){throw new IllegalStateException("POLICY_UNAVAILABLE");}
    }
}
