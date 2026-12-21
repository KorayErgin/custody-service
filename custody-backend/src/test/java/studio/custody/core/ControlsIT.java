package studio.custody.core;

import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.web.server.ResponseStatusException;
import studio.custody.security.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/postgres",
    "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
    "custody.identity.registry=true"})
class ControlsIT {
    @Autowired Ledger ledger;
    @Autowired RegistryAuthority registry;
    @Autowired Environment env;
    @Test void adminRoleCannotServeProduction(){
        assertThrows(IllegalStateException.class,()->new RuntimeBoundary(ledger.db).afterSingletonsInstantiated());
    }
    @Test void identityAndRevocation(){
        var f=UUID.randomUUID().toString();
        var a=new Actor(f,"maker","maker","owner");
        var db=ledger.db;
        db.update("insert into tenant(firm) values(?)",f);
        assertFalse(registry.active(a));
        db.update("insert into platform_identity values(?,'maker','owner','maker',?)",f,ledger.now()+100);
        assertTrue(registry.active(a,"t1"));
        assertFalse(registry.active(new Actor(f,"maker","risk","owner")));
        assertFalse(registry.active(new Actor(f,"maker","maker","other")));
        db.update("insert into token_revocation values(?,'t1')",f);
        assertFalse(registry.active(a,"t1"));
        assertTrue(registry.active(a,"t2"));
        db.update("update platform_identity set active_until=0 where firm=?",f);
        assertFalse(registry.active(a));
    }
    @Test void auditMustBeDurable(@TempDir Path dir) throws Exception {
        var archive=new AuditArchive(ledger.db,ledger.tx,ledger.clock,env,dir.toString());
        var db=ledger.db;
        var f=UUID.randomUUID().toString();
        var a=new Actor(f,"maker","maker","owner");
        db.update("insert into tenant(firm) values(?)",f);
        db.update("insert into policy values(?,'bitcoin','cold',80,120,4,1)",f);
        var body=ledger.json.createObjectNode().put("network","bitcoin");
        String id=ledger.write(a,"audit-wallet","wallet",body,()->ledger.prepare(a,body,false)).path("id").asText();
        var op=ledger.get(f,id,"wallet");
        assertThrows(ResponseStatusException.class,()->archive.requireArchived(op));
        var seq=db.queryForObject("select seq from audit_event where ref=?",Long.class,id);
        var file=dir.resolve(seq+".json");
        Files.writeString(file,"conflict");
        assertThrows(IllegalStateException.class,archive::export);
        assertEquals("conflict",Files.readString(file));
        assertThrows(ResponseStatusException.class,()->archive.requireArchived(op));
        Files.delete(file);
        archive.export();
        archive.requireArchived(op);
        assertEquals(Ledger.hash(Files.readString(file)),db.queryForObject(
            "select digest from audit_receipt where seq=?",String.class,seq));
        var saved=Files.readString(file);
        Files.writeString(file,"changed");
        assertThrows(ResponseStatusException.class,()->archive.requireArchived(op));
        Files.delete(file);
        assertThrows(ResponseStatusException.class,()->archive.requireArchived(op));
        Files.writeString(file,saved);
        archive.requireArchived(op);
        var pair=java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var config=new org.springframework.mock.env.MockEnvironment()
            .withProperty("custody.audit.archive-id","test-a")
            .withProperty("custody.audit.verifier-keys",java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()))
            .withProperty("custody.audit.retention-days","365");
        var locked=new AuditArchive(db,ledger.tx,ledger.clock,config,dir.toString());
        assertEquals("RETENTION_UNVERIFIED",assertThrows(ResponseStatusException.class,
            ()->locked.requireArchived(op)).getReason());
        var alerts=new AlertsMonitor(ledger,300,1,dir.toString());
        alerts.scan();
        String object=UUID.randomUUID().toString(),digest=Ledger.hash(saved);
        long at=ledger.now(),until=at+366L*86400;
        db.update("insert into retention_proof values(?,?,?,?,?)",seq,digest,object,at,until);
        assertThrows(ResponseStatusException.class,()->locked.requireArchived(op));
        var signer=java.security.Signature.getInstance("Ed25519");
        signer.initSign(pair.getPrivate());
        signer.update(RetentionVerifier.message("test-a",seq,digest,object,at,until));
        String signature=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign());
        db.update("insert into retention_signature values(?,?,?)",seq,RetentionVerifier.id(pair.getPublic()),signature);
        locked.requireArchived(op);
        var wrong=new AuditArchive(db,ledger.tx,ledger.clock,config.withProperty("custody.audit.archive-id","test-b"),dir.toString());
        assertThrows(ResponseStatusException.class,()->wrong.requireArchived(op));
        var alertSql="select count(*) from ops_alert where source_key=? and code='RETENTION_DELAY'";
        alerts.review(locked,ledger.now()+10);
        assertEquals(0,db.queryForObject(alertSql,Integer.class,"proof/"+seq));
        alerts.review(wrong,ledger.now()+10);
        alerts.review(wrong,ledger.now()+10);
        assertEquals(1,db.queryForObject(alertSql,Integer.class,"proof/"+seq));
        var longer=new AuditArchive(db,ledger.tx,ledger.clock,config.withProperty("custody.audit.archive-id","test-a")
            .withProperty("custody.audit.retention-days","367"),dir.toString());
        assertThrows(ResponseStatusException.class,()->longer.requireArchived(op));
        for(String table:new String[]{"audit_event","audit_receipt","retention_proof","retention_signature"}){
            for(String sql:new String[]{"delete from "+table+" where seq=?","update "+table+" set seq=seq where seq=?"})
                assertThrows(DataAccessException.class,()->db.update(sql,seq));
        }
    }
}
