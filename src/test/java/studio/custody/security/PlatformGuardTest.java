package studio.custody.security;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import static org.junit.jupiter.api.Assertions.*;

class PlatformGuardTest {
    private static final String D="1".repeat(64);
    private final List<Object> events=new ArrayList<>();
    private final ApplicationEventPublisher emitter=events::add;
    private final AtomicReference<byte[]> captured=new AtomicReference<>();
    private final AtomicReference<Actor> principal=new AtomicReference<>();
    private boolean binding;
    private JwtDecoder decoder=t->claims().build();
    private LiveAuthority live=(a,jti)->true;
    private SignatureVerifier verifier=r->new Signer("alpha","worker");
    private Runnable inController=()->{};

    private Jwt.Builder claims() {
        Instant now=Instant.now();
        return Jwt.withTokenValue("placeholder").header("alg","RS256").issuer("https://local.invalid")
                .audience(List.of("studio")).subject("worker").claim("jti","t1").issuedAt(now.minusSeconds(2))
                .expiresAt(now.plusSeconds(300)).claim("firm","alpha").claim("role","checker")
                .claim("person","opaque-1");
    }

    private MockHttpServletRequest request(String verb,String path) {
        var req=new MockHttpServletRequest(verb,path);
        req.addHeader("Authorization","Bearer fixture");
        if ("POST".equals(verb)) {
            req.addHeader("X-Signature","opaque");
            req.addHeader("Idempotency-Key","request-key-001");
            req.setContentType("application/json");
            req.setContent("{ \"value\" : 1 }".getBytes(StandardCharsets.UTF_8));
        }
        return req;
    }

    private int run(MockHttpServletRequest request) throws Exception {
        var response=new MockHttpServletResponse();
        var guard=new PlatformGuard(decoder,"https://local.invalid","studio",live,verifier,emitter,binding);
        guard.doFilter(request,response,(req,res)->{
            principal.set((Actor) SecurityContextHolder.getContext().getAuthentication().getPrincipal());
            captured.set(req.getInputStream().readAllBytes());
            inController.run();
        });
        return response.getStatus();
    }

    @Test void certificateBoundJwtMustMatchTlsPeer() throws Exception {
        binding=true;
        var req=request("GET","/v1/networks");
        req.setSecure(true);
        assertEquals(401,run(req));
        var factory=javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
        factory.init((java.security.KeyStore)null);
        var cert=((javax.net.ssl.X509TrustManager)factory.getTrustManagers()[0]).getAcceptedIssuers()[0];
        String thumb=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
        decoder=t->claims().claim("cnf",java.util.Map.of("x5t#S256",thumb)).build();
        req.addHeader("X-Client-Cert",thumb);
        assertEquals(401,run(req));
        req.setAttribute("jakarta.servlet.request.X509Certificate",new java.security.cert.X509Certificate[]{cert});
        assertEquals(200,run(req));
        decoder=t->claims().claim("cnf",java.util.Map.of("x5t#S256","x".repeat(43))).build();
        assertEquals(401,run(req));
        binding=false;
        assertEquals(401,run(req));
    }

    @Test void tokenAlwaysRequired() throws Exception {
        var req=request("GET","/v1/networks");
        req.removeHeader("Authorization");
        assertEquals(401,run(req));
        assertInstanceOf(SecurityDenied.class,events.getFirst());
        assertFalse(events.getFirst().toString().contains("fixture"));
        req.addHeader("Authorization","Bearer fixture");
        assertEquals(200,run(req));
        assertEquals(new Actor("alpha","worker","checker","opaque-1"),principal.get());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test void tokenAndAuthorityChecks() throws Exception {
        var req=request("GET","/v1/networks");
        decoder=t->claims().issuer("https://other.invalid").build();
        assertEquals(401,run(req));
        decoder=t->claims().audience(List.of("other")).build();
        assertEquals(401,run(req));
        decoder=t->claims().issuedAt(Instant.now().minusSeconds(1200)).build();
        assertEquals(401,run(req));
        decoder=t->claims().build();
        live=(a,jti)->false;
        assertEquals(401,run(req));
        live=null;
        assertEquals(503,run(req));
        assertNull(principal.get());
    }

    @Test void signedRequestKeepsRawBody() throws Exception {
        var req=request("POST","/v1/transfers");
        req.setQueryString("q=1%20a");
        byte[] original=req.getContentAsByteArray();
        verifier=message->{
            assertArrayEquals(original,message.body());
            assertEquals("POST",message.method());
            assertEquals("q=1%20a",message.query());
            assertEquals("request-key-001",message.idempotencyKey());
            assertEquals("/v1/transfers",message.rawPath());
            message.body()[0]=0;
            return new Signer("alpha","worker");
        };
        assertEquals(200,run(req));
        assertArrayEquals(original,captured.get());
    }

    @Test void noPostBypass() throws Exception {
        for (String path : List.of("/v1/wallets","/v1/transfers","/v1/freeze","/new")) {
            var req=request("POST",path);
            req.removeHeader("X-Signature");
            assertEquals(401,run(req));
            verifier=null;
            assertEquals(503,run(request("POST",path)));
            verifier=r->null;
            assertEquals(401,run(request("POST",path)));
            verifier=r->new Signer("beta","worker");
            assertEquals(403,run(request("POST",path)));
            verifier=r->new Signer("alpha","other");
            assertEquals(403,run(request("POST",path)));
        }
        assertNull(captured.get());
    }

    @Test void rejectsAmbiguousContent() throws Exception {
        var req=request("POST","/v1/transfers");
        req.addHeader("X-Signature","duplicate");
        assertEquals(400,run(req));
        req=request("POST","/v1/transfers");
        req.setContent("{\"a\":1,\"a\":2}".getBytes(StandardCharsets.UTF_8));
        assertEquals(400,run(req));
        req=request("POST","/v1/transfers");
        req.setContent(new byte[4097]);
        assertEquals(413,run(req));
        assertNull(principal.get());
    }

    @Test void mfaIsBoundToDecision() throws Exception {
        String path="/v1/transfers/123/decisions";
        assertEquals(401,run(request("POST",path)));
        decoder=t->claims().claim("digest",Access.challenge(D,"approve"))
                .claim("mfa_at",Instant.now().getEpochSecond()-5).build();
        var access=new Access(emitter);
        inController=()->{
            access.checkDecision(D,"approve");
            assertThrows(AccessDeniedException.class,()->access.checkDecision(D,"reject"));
            assertThrows(AccessDeniedException.class,()->access.checkDecision("0".repeat(64),"approve"));
        };
        assertEquals(200,run(request("POST",path)));
        assertEquals(401,run(request("GET","/v1/networks")));
        decoder=t->claims().claim("digest",Access.challenge(D,"approve"))
                .claim("mfa_at",Instant.now().getEpochSecond()-121).build();
        assertEquals(401,run(request("POST",path)));
    }
}
