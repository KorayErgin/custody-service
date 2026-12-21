package studio.custody.core;

import java.util.Map;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import studio.custody.security.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:writeauthority;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "custody.security.issuer=https://local.invalid","custody.security.audience=studio"})
@AutoConfigureMockMvc @ActiveProfiles("test")
@Import({ProxyTest.Setup.class,WriteAuthorityTest.Setup.class})
class WriteAuthorityTest {
    static class Directory implements LiveAuthority {
        int calls, revokeAt;
        public boolean active(Actor a,String id){
            assertEquals("test",id);
            assertEquals("alpha",a.firm());
            assertEquals(calls>0,TransactionSynchronizationManager.isActualTransactionActive());
            return ++calls!=revokeAt;
        }
    }
    @TestConfiguration static class Setup {
        @Bean @Primary Directory directory(){return new Directory();}
    }
    @Autowired MockMvc mvc;
    @Autowired Ledger l;
    @Autowired Directory directory;
    @Autowired ControlService controls;

    @Test void revokedTokenBlocksWriteAndLateRevocationRollsBack() throws Exception {
        var db=l.db;
        db.update("insert into tenant(firm) values('alpha')");
        db.update("insert into policy values('alpha','bitcoin','cold',80,120,4,1)");
        String key="request-key-12345";
        for(int revokeAt:new int[]{2,3,4}){
            directory.calls=0;
            directory.revokeAt=revokeAt;
            boolean ok=revokeAt==4;
            mvc.perform(post("/v1/wallets").header("Authorization","Bearer maker")
                .header("X-Signature","maker").header("Idempotency-Key",key)
                .contentType("application/json").content("{\"network\":\"bitcoin\"}"))
                .andExpect(status().is(ok?200:401));
            assertEquals(Math.min(3,revokeAt),directory.calls);
            for(String table:new String[]{"operation","replay","ops_receipt"})
                assertEquals(ok?1:0,db.queryForObject("select count(*) from "+table,Integer.class));
        }
        var unknown=Map.of("found",false);
        assertNotEquals(unknown,controls.receipt(new Actor("alpha","maker","maker","maker"),key));
        assertNotEquals(unknown,controls.receipt(new Actor("alpha","risk","risk","risk"),key));
        assertEquals(unknown,controls.receipt(new Actor("alpha","maker","checker","maker"),key));
        assertEquals(unknown,controls.receipt(new Actor("alpha","maker","maker","other"),key));
        assertEquals(unknown,controls.receipt(new Actor("beta","maker","maker","maker"),key));
        db.update("update ops_receipt set owner_hash=null");
        assertEquals(unknown,controls.receipt(new Actor("alpha","maker","maker","maker"),key));
    }
}
