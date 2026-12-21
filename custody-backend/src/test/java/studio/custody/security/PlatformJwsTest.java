package studio.custody.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class PlatformJwsTest {
    private static final Clock CLOCK=Clock.fixed(Instant.ofEpochSecond(10000),ZoneOffset.UTC);
    private static final byte[] BODY="{ \"amount\": \"10\" }".getBytes(StandardCharsets.UTF_8);
    private static KeyPair first,second;
    @TempDir Path dir;
    private final MockEnvironment env=new MockEnvironment();
    private PlatformJws verifier;

    @BeforeAll static void init() throws Exception {
        var generator=KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        first=generator.generateKeyPair();
        second=generator.generateKeyPair();
    }
    private void pin(int index,String kid,String firm,KeyPair pair) throws Exception {
        var path=dir.resolve(index+".pem");
        Files.writeString(path,"-----BEGIN PUBLIC KEY-----\n"
            +Base64.getEncoder().encodeToString(pair.getPublic().getEncoded())+"\n-----END PUBLIC KEY-----\n");
        String base="custody.signature.jws.keys["+index+"].";
        env.withProperty(base+"kid",kid).withProperty(base+"actor","maker")
            .withProperty(base+"firm",firm).withProperty(base+"pem",path.toString());
    }
    @BeforeEach void setup() throws Exception {
        env.withProperty("custody.signature.jws.audience","proxy");
        pin(0,"one","alpha",first);
        pin(1,"two","beta",second);
        verifier=new PlatformJws(env,CLOCK);
    }
    private ObjectNode claims() throws Exception {
        return new ObjectMapper().createObjectNode().put("aud","proxy").put("firm","alpha")
            .put("actor","maker").put("iat",9999).put("exp",10059).put("method","POST")
            .put("rawPath","/v1/transfers").put("query","page=1").put("contentType","application/json")
            .put("idempotencyKey","request-key-01")
            .put("bodySha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(BODY)));
    }
    private String sign(ObjectNode payload,String kid,KeyPair key) throws Exception {
        var header=new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid)
            .type(new JOSEObjectType("custody-request+jws")).build();
        var jws=new JWSObject(header,new Payload(payload.toString()));
        jws.sign(new RSASSASigner(key.getPrivate()));
        return jws.serialize();
    }
    private SignedRequest request(String signature){
        return new SignedRequest("POST","/v1/transfers","page=1","application/json","request-key-01",BODY,signature);
    }
    @Test void acceptsBothPinnedSigners() throws Exception {
        assertEquals(new Signer("alpha","maker"),verifier.verify(request(sign(claims(),"one",first))));
        assertEquals(new Signer("beta","maker"),verifier.verify(request(sign(claims().put("firm","beta"),"two",second))));
    }
    @Test void bindsEveryField() throws Exception {
        for(String name:List.of("aud","actor","firm","method","rawPath","query","contentType","idempotencyKey","bodySha256"))
            assertNull(verifier.verify(request(sign(claims().put(name,"changed"),"one",first))),name);
        var signed=sign(claims(),"one",first);
        assertNull(verifier.verify(new SignedRequest("POST","/v1/transfers","page=1","application/json",
            "request-key-01","{}".getBytes(StandardCharsets.UTF_8),signed)));
    }
    @Test void rejectsUntrustedAndExpiredProofs() throws Exception {
        assertNull(verifier.verify(request(sign(claims(),"one",second))));
        assertNull(verifier.verify(request(sign(claims(),"unknown",first))));
        assertNull(verifier.verify(request(sign(claims(),null,first))));
        assertNull(verifier.verify(request("broken")));
        for(var payload:List.of(claims().put("exp",10000),claims().put("iat",10001),
                claims().put("exp",10060),claims().put("iat","9999"),claims().put("extra",1)))
            assertNull(verifier.verify(request(sign(payload,"one",first))));
    }
    @Test void refusesSharedKeyAndDuplicateKid() throws Exception {
        pin(1,"one","beta",second);
        assertThrows(IllegalArgumentException.class,()->new PlatformJws(env,CLOCK));
        pin(1,"two","beta",first);
        assertThrows(IllegalArgumentException.class,()->new PlatformJws(env,CLOCK));
    }
    @Test void optInOnly(){
        var runner=new ApplicationContextRunner().withUserConfiguration(PlatformJws.class)
            .withBean(Clock.class,()->CLOCK);
        runner.run(c->assertTrue(c.getBeansOfType(SignatureVerifier.class).isEmpty()));
        runner.withInitializer(c->c.getEnvironment().getPropertySources().addFirst(
            env.getPropertySources().get("mockProperties")))
            .withPropertyValues("custody.signature.jws.enabled=true")
            .run(c->assertNotNull(c.getBean(SignatureVerifier.class)));
    }
}
