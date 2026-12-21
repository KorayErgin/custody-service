package studio.custody.security;

import com.fasterxml.jackson.core.JsonParser;
import studio.custody.core.CustodyError;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.filter.OncePerRequestFilter;

final class PlatformGuard extends OncePerRequestFilter {
    private static final int LIMIT = 4096;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_:.@-]{0,127}");
    private static final Set<String> ROLES = Set.of("maker","checker","reader","risk");
    private static final ObjectMapper STRICT = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final JwtDecoder decoder;
    private final boolean requireBinding;
    private final String issuer, audience;
    private final LiveAuthority authority;
    private final SignatureVerifier signatures;
    private final ApplicationEventPublisher events;

    PlatformGuard(JwtDecoder decoder, String issuer, String audience, LiveAuthority authority,
                  SignatureVerifier signatures, ApplicationEventPublisher events) {
        this(decoder,issuer,audience,authority,signatures,events,false);
    }

    PlatformGuard(JwtDecoder decoder, String issuer, String audience, LiveAuthority authority,
                  SignatureVerifier signatures, ApplicationEventPublisher events,boolean requireBinding) {
        this.requireBinding=requireBinding;
        this.decoder = decoder;
        this.issuer = issuer;
        this.audience = audience;
        this.authority = authority;
        this.signatures = signatures;
        this.events = events;
    }

    private static final class Denial extends RuntimeException {
        final int status;
        Denial(int status, String reason) { super(reason); this.status = status; }
    }

    private static String identifier(Jwt jwt, String claim) {
        if (jwt.getClaims().get(claim) instanceof String s && ID.matcher(s).matches()) return s;
        throw new Denial(401,"INVALID_IDENTITY");
    }

    private Jwt authenticate(HttpServletRequest req) {
        String auth = req.getHeader("Authorization");
        if (auth == null || auth.length() > 16391 || !auth.matches("(?i)Bearer [A-Za-z0-9._~-]+"))
            throw new Denial(401,"TOKEN_REQUIRED");
        if (decoder == null || issuer.isBlank() || audience.isBlank() || authority == null)
            throw new Denial(503,"IDENTITY_UNAVAILABLE");
        try {
            Jwt jwt = decoder.decode(auth.substring(7));
            Instant now = Instant.now(), issued = jwt.getIssuedAt(), exp = jwt.getExpiresAt();
            if (!issuer.equals(jwt.getClaimAsString("iss")) || !jwt.getAudience().contains(audience)
                    || issued == null || exp == null || issued.isAfter(now) || !exp.isAfter(now)
                    || exp.isAfter(issued.plusSeconds(900))
                    || (jwt.getNotBefore() != null && jwt.getNotBefore().isAfter(now))
                    || !ROLES.contains(identifier(jwt,"role")))
                throw new Denial(401,"INVALID_IDENTITY");
            return jwt;
        } catch (RuntimeException invalid) {
            throw new Denial(401,"INVALID_IDENTITY");
        }
    }

    // RFC 8705 section 3.1. Only the container's TLS peer certificate is authoritative.
    private void certificate(HttpServletRequest req, Jwt token) {
        if(!requireBinding && !token.hasClaim("cnf"))return;
        Object peer=req.getAttribute("jakarta.servlet.request.X509Certificate");
        if(req.isSecure() && peer instanceof java.security.cert.X509Certificate[] chain
                && chain.length>0 && chain[0]!=null && token.getClaims().get("cnf") instanceof Map<?,?> cnf
                && cnf.size()==1 && cnf.get("x5t#S256") instanceof String thumb){
            try {
                byte[] hash=java.security.MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                if(Base64.getUrlEncoder().withoutPadding().encodeToString(hash).equals(thumb))return;
            } catch(java.security.GeneralSecurityException invalid) {
                throw new Denial(401,"CERTIFICATE_BINDING");
            }
        }
        throw new Denial(401,"CERTIFICATE_BINDING");
    }

    private Access.Proof proof(HttpServletRequest req, Jwt jwt, Actor actor) {
        boolean decision = req.getMethod().equals("POST") && req.getRequestURI().endsWith("/decisions");
        if (!decision) {
            if (jwt.hasClaim("digest")) throw new Denial(401,"UNEXPECTED_CHALLENGE");
            return null;
        }
        Object at = jwt.getClaims().get("mfa_at");
        if (!"checker".equals(actor.role()) || !(at instanceof Long || at instanceof Integer)
                || !(jwt.getClaims().get("digest") instanceof String d) || !d.matches("[a-f0-9]{64}"))
            throw new Denial(401,"MFA_REQUIRED");
        long timestamp = ((Number)at).longValue();
        if (timestamp > jwt.getIssuedAt().getEpochSecond() || timestamp < Instant.now().getEpochSecond()-120)
            throw new Denial(401,"MFA_REQUIRED");
        return new Access.Proof(d, timestamp, jwt.getExpiresAt());
    }

    private HttpServletRequest post(HttpServletRequest req, Actor actor) throws IOException {
        String signature = req.getHeader("X-Signature"), key = req.getHeader("Idempotency-Key");
        if (signature == null || signature.isBlank()) throw new Denial(401,"SIGNATURE_REQUIRED");
        if (signature.length()>8192 || !signature.matches("[!-~]+") || signature.contains(","))
            throw new Denial(401,"INVALID_SIGNATURE");
        if (signatures == null) throw new Denial(503,"SIGNATURE_VERIFIER_UNAVAILABLE");
        if (key == null || !key.matches("[A-Za-z0-9_-]{12,80}")) throw new Denial(400,"INVALID_KEY");
        if (req.getHeader("Transfer-Encoding") != null || req.getContentLengthLong() < 0
                || req.getContentLengthLong() > LIMIT) throw new Denial(413,"INVALID_LENGTH");
        if (req.getHeader("Content-Encoding") != null) throw new Denial(415,"UNSUPPORTED_ENCODING");
        String media = Objects.toString(req.getContentType(),"");
        byte[] body = req.getInputStream().readNBytes(LIMIT+1);
        if (body.length != req.getContentLengthLong()) throw new Denial(400,"INVALID_LENGTH");
        if (body.length > 0) {
            if (!media.matches("(?i)application/json(?:; *charset=UTF-8)?")) throw new Denial(415,"JSON_ONLY");
            try {
                if (!STRICT.readTree(body).isObject()) throw new Denial(400,"INVALID_JSON");
            } catch (IOException invalid) {
                throw new Denial(400,"INVALID_JSON");
            }
        }
        var message = new SignedRequest(req.getMethod(), req.getRequestURI(),
                Objects.toString(req.getQueryString(),""), media, key, body, signature);
        Signer signer;
        try { signer = signatures.verify(message); }
        catch (RuntimeException unavailable) { throw new Denial(503,"SIGNATURE_VERIFIER_UNAVAILABLE"); }
        if (signer == null) throw new Denial(401,"INVALID_SIGNATURE");
        if (!actor.firm().equals(signer.firm()) || !actor.actor().equals(signer.actor()))
            throw new Denial(403,"SIGNER_MISMATCH");
        return new Buffered(req,body);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
            throws IOException, ServletException {
        Actor actor = null;
        HttpServletRequest wrapped;
        res.setHeader("Cache-Control","no-store");
        try {
            if (!Set.of("GET","POST").contains(req.getMethod())) throw new Denial(405,"METHOD_NOT_ALLOWED");
            for (String name : List.of("Authorization","Content-Length","Content-Type","X-Signature","Idempotency-Key")) {
                if (Collections.list(req.getHeaders(name)).size()>1) throw new Denial(400,"AMBIGUOUS_HEADERS");
            }
            Jwt jwt=authenticate(req);
            certificate(req,jwt);
            actor=new Actor(identifier(jwt,"firm"),identifier(jwt,"sub"),identifier(jwt,"role"),identifier(jwt,"person"));
            String tokenId=identifier(jwt,"jti");
            Access.Proof proof=proof(req,jwt,actor);
            boolean active;
            try { active=authority.active(actor,tokenId); }
            catch (RuntimeException unavailable) { throw new Denial(503,"IDENTITY_UNAVAILABLE"); }
            if (!active) throw new Denial(401,"INVALID_IDENTITY");
            wrapped="POST".equals(req.getMethod()) ? post(req,actor) : req;
            if (!jwt.getExpiresAt().isAfter(Instant.now())) throw new Denial(401,"INVALID_IDENTITY");
            var authentication=UsernamePasswordAuthenticationToken.authenticated(actor,null,
                    List.of(new SimpleGrantedAuthority("ROLE_"+actor.role().toUpperCase(Locale.ROOT))));
            authentication.setDetails(new Access.Grant(actor,tokenId,jwt.getExpiresAt(),proof,authority));
            var context=SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
        } catch (Denial d) {
            int status=d.status;
            String code=d.getMessage();
            try {
                events.publishEvent(new SecurityDenied(actor==null?"":actor.firm(),
                        actor==null?"":actor.actor(),code,status));
            } catch (RuntimeException unavailable) {
                status=503;
                code="AUDIT_UNAVAILABLE";
            }
            if (status==401) res.setHeader("WWW-Authenticate","Bearer");
            res.setStatus(status);
            res.setContentType("application/json");
            res.getWriter().write(STRICT.writeValueAsString(CustodyError.of(code).body()));
            return;
        }
        try { chain.doFilter(wrapped,res); }
        finally { SecurityContextHolder.clearContext(); }
    }

    private static final class Buffered extends HttpServletRequestWrapper {
        private final byte[] data;
        Buffered(HttpServletRequest request,byte[] data) { super(request); this.data=data; }
        @Override public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(),StandardCharsets.UTF_8));
        }
        @Override public ServletInputStream getInputStream() {
            return new ServletInputStream() {
                final ByteArrayInputStream source=new ByteArrayInputStream(data);
                public boolean isFinished() { return source.available()==0; }
                public boolean isReady() { return true; }
                public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
                public int read() { return source.read(); }
                public int read(byte[] b,int off,int len) { return source.read(b,off,len); }
            };
        }
    }
}
