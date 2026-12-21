package studio.custody.core;

import java.security.*;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class RetentionVerifierTest {
    @Test void independentSignatureBindsAllFieldsAndSupportsRotation() throws Exception {
        var gen=KeyPairGenerator.getInstance("Ed25519");
        var current=gen.generateKeyPair();
        var next=gen.generateKeyPair();
        String one=Base64.getEncoder().encodeToString(current.getPublic().getEncoded());
        String two=Base64.getEncoder().encodeToString(next.getPublic().getEncoded());
        var env=new MockEnvironment().withProperty("custody.audit.archive-id","store");
        assertThrows(IllegalStateException.class,()->new RetentionVerifier(env));
        env.withProperty("custody.audit.verifier-keys",one+","+one);
        assertThrows(IllegalStateException.class,()->new RetentionVerifier(env));
        var v=new RetentionVerifier(env.withProperty("custody.audit.verifier-keys",one+","+two));
        var signer=Signature.getInstance("Ed25519");
        signer.initSign(current.getPrivate());
        String digest="a".repeat(64),kid=RetentionVerifier.id(current.getPublic());
        signer.update(("custody-retention-v1\nstore\n1\n"+digest+"\nb2Jq\n123\n456")
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String sig=Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign());
        assertTrue(v.accepts(kid,sig,1,digest,"obj",123,456));
        assertFalse(v.accepts(kid,sig,2,digest,"obj",123,456));
        assertFalse(v.accepts(kid,sig,1,"b".repeat(64),"obj",123,456));
        assertFalse(v.accepts(kid,sig,1,digest,"other",123,456));
        assertFalse(v.accepts(kid,sig,1,digest,"obj",124,456));
        assertFalse(v.accepts(kid,sig,1,digest,"obj",123,457));
        assertFalse(v.accepts(kid,sig+"=",1,digest,"obj",123,456));
        assertFalse(v.accepts(RetentionVerifier.id(next.getPublic()),sig,1,digest,"obj",123,456));
        var retired=new RetentionVerifier(env.withProperty("custody.audit.verifier-keys",two));
        assertFalse(retired.accepts(kid,sig,1,digest,"obj",123,456));
    }
    @Test void noUnprotectedDispatch(){
        var worker=new Dispatcher(null,null);
        worker.enabled=true;
        assertThrows(IllegalStateException.class,worker::validate);
    }
}
