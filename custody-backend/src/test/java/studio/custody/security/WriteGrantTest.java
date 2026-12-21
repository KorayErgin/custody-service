package studio.custody.security;

import java.time.Instant;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class WriteGrantTest {
    final Actor actor=new Actor("alpha","user","checker","opaque");
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void grant(Instant expires,long mfa,LiveAuthority live){
        var auth=UsernamePasswordAuthenticationToken.authenticated(actor,null,java.util.List.of());
        auth.setDetails(new Access.Grant(actor,"secret-jti",expires,new Access.Proof("digest",mfa,expires),live));
        assertFalse(auth.toString().contains("secret-jti"));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
    void denied(String code){
        assertEquals(code,assertThrows(ResponseStatusException.class,()->Access.revalidate(actor)).getReason());
    }
    @Test void requireSamePersonLiveTokenAndFreshMfa(){
        denied("INVALID_IDENTITY");
        var now=Instant.now();
        var exp=now.plusSeconds(60);
        grant(exp,now.getEpochSecond(),(a,id)->a.equals(actor) && id.equals("secret-jti"));
        Access.revalidate(actor);
        assertThrows(ResponseStatusException.class,()->Access.revalidate(new Actor("beta","user","checker","opaque")));
        grant(now.minusSeconds(1),now.getEpochSecond(),(a,id)->true);
        denied("INVALID_IDENTITY");
        grant(exp,now.getEpochSecond()-121,(a,id)->true);
        denied("MFA_REQUIRED");
        grant(exp,now.getEpochSecond(),(a,id)->{throw new IllegalStateException();});
        denied("IDENTITY_UNAVAILABLE");
    }
}
