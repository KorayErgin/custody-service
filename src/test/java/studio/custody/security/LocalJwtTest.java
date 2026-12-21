package studio.custody.security;

import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import static org.junit.jupiter.api.Assertions.*;

class LocalJwtTest {
    @Test void validatesEphemeralIssuerAndRejectsOtherSigner() throws Exception {
        var keys=KeyPairGenerator.getInstance("RSA");
        keys.initialize(2048);
        var trusted=keys.generateKeyPair();
        var decoder=NimbusJwtDecoder.withPublicKey((RSAPublicKey)trusted.getPublic()).build();
        var guard=new PlatformGuard(decoder,"https://issuer.invalid","custody",
            (actor,jti)->"active".equals(jti),null,event->{});
        var now=Instant.now();
        var claims=new JWTClaimsSet.Builder().issuer("https://issuer.invalid").audience("custody")
            .subject("user").issueTime(Date.from(now.minusSeconds(1))).expirationTime(Date.from(now.plusSeconds(180)))
            .claim("firm","a").claim("person","p").claim("role","reader").jwtID("active").build();
        for(var pair:java.util.List.of(trusted,keys.generateKeyPair())){
            var token=new SignedJWT(new JWSHeader(JWSAlgorithm.RS256),claims);
            token.sign(new RSASSASigner(pair.getPrivate()));
            var request=new MockHttpServletRequest("GET","/v1/networks");
            request.addHeader("Authorization","Bearer "+token.serialize());
            var response=new MockHttpServletResponse();
            guard.doFilter(request,response,(req,res)->((MockHttpServletResponse)res).setStatus(204));
            assertEquals(pair==trusted?204:401,response.getStatus());
        }
    }
}
