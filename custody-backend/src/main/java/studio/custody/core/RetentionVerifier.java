package studio.custody.core;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/** Independent archive operator signs only after checking retained content and lock expiry. */
final class RetentionVerifier {
    private final String archive;
    private final Map<String,PublicKey> keys=new HashMap<>();
    RetentionVerifier(Environment env){
        archive=env.getRequiredProperty("custody.audit.archive-id");
        if(!archive.matches("[a-zA-Z0-9_.-]{1,64}"))throw new IllegalStateException("Invalid archive identifier");
        String[] pins=env.getRequiredProperty("custody.audit.verifier-keys").split(",",-1);
        if(pins.length>4)throw new IllegalStateException("Too many retention keys");
        try{
            for(String pin:pins){
                var encoded=Base64.getDecoder().decode(pin.trim());
                var key=KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(encoded));
                if(!Arrays.equals(key.getEncoded(),encoded) || keys.putIfAbsent(id(key),key)!=null)
                    throw new IllegalStateException("Invalid retention key");
            }
        }catch(GeneralSecurityException | IllegalArgumentException invalid){
            throw new IllegalStateException("Invalid retention key");
        }
    }
    static String id(PublicKey key) throws GeneralSecurityException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getEncoded()));
    }
    static byte[] message(String archive,long seq,String digest,String object,long verified,long until){
        String ref=Base64.getUrlEncoder().withoutPadding().encodeToString(object.getBytes(StandardCharsets.UTF_8));
        return ("custody-retention-v1\n"+archive+"\n"+seq+"\n"+digest+"\n"+ref+"\n"+verified+"\n"+until)
            .getBytes(StandardCharsets.UTF_8);
    }
    boolean accepts(String kid,String signed,long seq,String digest,String object,long verified,long until){
        var key=keys.get(kid);
        if(key==null || signed==null || !signed.matches("[A-Za-z0-9_-]{86}"))return false;
        try{
            var bytes=Base64.getUrlDecoder().decode(signed);
            if(!Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(signed))return false;
            var verifier=Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(message(archive,seq,digest,object,verified,until));
            return verifier.verify(bytes);
        }catch(GeneralSecurityException | IllegalArgumentException invalid){return false;}
    }
    boolean confirmed(JdbcTemplate db,long seq,String digest,long now,long minimum){
        return db.query("""
            select s.key_id,s.signature,p.object_id,p.verified_at,p.retained_until
            from retention_proof p join retention_signature s on s.seq=p.seq
            join audit_receipt r on r.seq=p.seq
            where p.seq=? and p.digest=r.digest and p.digest=?
            and p.verified_at between r.archived and ? and p.retained_until>=? and p.retained_until>?
            """,(r,i)->accepts(r.getString(1),r.getString(2),seq,digest,r.getString(3),r.getLong(4),r.getLong(5)),
            seq,digest,now,minimum,now).contains(true);
    }
}
