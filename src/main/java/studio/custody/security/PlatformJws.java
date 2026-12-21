package studio.custody.security;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.text.ParseException;
import java.time.Clock;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Optional local contract, not a Vault signing implementation. Keys are pinned at startup.
 * Fresh retries bind to the same durable Ledger idempotency key.
 */
@Component
@ConditionalOnProperty(name="custody.signature.jws.enabled",havingValue="true")
final class PlatformJws implements SignatureVerifier {
    private static final String PREFIX="custody.signature.jws.";
    private static final ObjectMapper JSON=new ObjectMapper()
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final String IDENTIFIER="[A-Za-z0-9][A-Za-z0-9_:.@-]{0,127}";
    record Binding(String kid,String firm,String actor,String pem){}
    private record Trusted(Signer signer,RSAPublicKey key){}
    private final Map<String,Trusted> trusted;
    private final String audience;
    private final Clock clock;

    PlatformJws(Environment env,Clock clock) throws IOException,GeneralSecurityException {
        this.clock=clock;
        audience=env.getRequiredProperty(PREFIX+"audience");
        var bindings=Binder.get(env).bind(PREFIX+"keys",Bindable.listOf(Binding.class)).orElse(List.of());
        if(audience.isBlank() || bindings.isEmpty()) throw new IllegalArgumentException("Missing JWS configuration");
        var entries=new HashMap<String,Trusted>();
        var moduli=new HashSet<java.math.BigInteger>();
        for(var b:bindings){
            if(!valid(b.kid()) || !valid(b.firm()) || !valid(b.actor()) || entries.containsKey(b.kid()))
                throw new IllegalArgumentException("Invalid JWS key binding");
            Path path=Path.of(b.pem());
            if(!path.isAbsolute() || !Files.isRegularFile(path) || Files.size(path)>16384)
                throw new IllegalArgumentException("Expected a local public key");
            String pem=Files.readString(path,StandardCharsets.US_ASCII).strip();
            String begin="-----BEGIN PUBLIC KEY-----",end="-----END PUBLIC KEY-----";
            if(!pem.startsWith(begin) || !pem.endsWith(end)) throw new IllegalArgumentException("Expected SPKI PEM");
            var bytes=Base64.getDecoder().decode(pem.substring(begin.length(),pem.length()-end.length())
                .replaceAll("\\s",""));
            var key=(RSAPublicKey)KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(bytes));
            if(key.getModulus().bitLength()<2048 || !moduli.add(key.getModulus()))
                throw new IllegalArgumentException("Unsupported or reused JWS key");
            entries.put(b.kid(),new Trusted(new Signer(b.firm(),b.actor()),key));
        }
        trusted=Map.copyOf(entries);
    }

    private static boolean valid(String value){return value!=null && value.matches(IDENTIFIER);}
    private static boolean integer(JsonNode value){return value.isIntegralNumber() && value.canConvertToLong();}
    private static boolean match(JsonNode object,String key,String value){
        return value!=null && value.equals(object.path(key).textValue());
    }
    @Override public Signer verify(SignedRequest request){
        String compact=request.signature();
        if(compact==null || compact.length()>8192 || !"POST".equals(request.method())) return null;
        try {
            String[] parts=compact.split("\\.",-1);
            if(parts.length!=3) return null;
            for(String part:parts){
                if(part.isEmpty() || !part.equals(Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(Base64.getUrlDecoder().decode(part)))) return null;
            }
            var header=JSON.readTree(Base64.getUrlDecoder().decode(parts[0]));
            if(header==null || !header.isObject() || header.size()!=3
                || !match(header,"alg","RS256") || !match(header,"typ","custody-request+jws")) return null;
            String kid=header.path("kid").textValue();
            Trusted entry=kid==null?null:trusted.get(kid);
            if(entry==null) return null;
            var jws=JWSObject.parse(compact);
            if(!jws.verify(new RSASSAVerifier(entry.key()))) return null;
            var data=JSON.readTree(jws.getPayload().toBytes());
            if(data==null || !data.isObject() || data.size()!=11
                || !integer(data.path("iat")) || !integer(data.path("exp"))) return null;
            long issued=data.path("iat").longValue(), expires=data.path("exp").longValue();
            long now=clock.instant().getEpochSecond();
            if(issued>now || issued<now-60 || expires<=now || expires>issued+60) return null;
            var actor=entry.signer();
            String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(request.body()));
            return match(data,"aud",audience) && match(data,"firm",actor.firm()) && match(data,"actor",actor.actor())
                && match(data,"method",request.method()) && match(data,"rawPath",request.rawPath())
                && match(data,"query",request.query()) && match(data,"contentType",request.contentType())
                && match(data,"idempotencyKey",request.idempotencyKey()) && match(data,"bodySha256",digest)
                ?actor:null;
        } catch(IOException | JOSEException | ParseException | IllegalArgumentException invalid){
            return null;
        } catch(NoSuchAlgorithmException unavailable){
            throw new IllegalStateException(unavailable);
        }
    }
}
