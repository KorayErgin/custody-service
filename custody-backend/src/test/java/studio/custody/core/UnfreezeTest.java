package studio.custody.core;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:unlock;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "custody.security.issuer=https://local.invalid","custody.security.audience=studio"})
@AutoConfigureMockMvc @ActiveProfiles("test") @Import({ProxyTest.Setup.class,UnfreezeTest.Setup.class})
class UnfreezeTest {
    @TestConfiguration static class Setup {
        final Set<String> revoked=new HashSet<>();
        @Bean @Primary DispatchAuthority authority(){return a->!revoked.contains(a.actor());}
    }
    @Autowired Setup setup;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper mapper;
    private static final String PATH="/v1/unfreeze-requests";
    @BeforeEach void init(){
        setup.revoked.clear();
        for(String t:List.of("unfreeze_vote","unfreeze_request","replay","tenant")) db.update("delete from "+t);
        db.update("insert into tenant(firm,frozen) values('alpha',true),('beta',true)");
    }
    JsonNode send(String token,String path,String body,String key,int code) throws Exception {
        var res=mvc.perform(post(path).header("Authorization","Bearer "+token).header("X-Signature",token.split("_")[0])
            .header("Idempotency-Key",Ledger.hash(key)).contentType("application/json").content(body))
            .andExpect(status().is(code)).andReturn();
        return mapper.readTree(res.getResponse().getContentAsByteArray());
    }
    JsonNode vote(JsonNode r,String actor,String choice,String key,int status) throws Exception {
        String digest=r.path("digest").asText();
        String body=mapper.createObjectNode().put("digest",digest).put("decision",choice).toString();
        String challenge=Ledger.hash(mapper.writeValueAsString(List.of("custody-decision-v1",digest,choice)));
        return send(actor+"_"+challenge,PATH+"/"+r.path("id").asText()+"/decisions",body,key,status);
    }
    boolean frozen(String firm){return db.queryForObject("select frozen from tenant where firm=?",Boolean.class,firm);}
    @Test void requiresTwoCurrentCheckersAndReplaysOnce() throws Exception {
        var r=send("risk",PATH,"{}","start",200);
        assertEquals(r,send("risk",PATH,"{}","start",200));
        send("risk",PATH,"{}","again",409);
        assertEquals("PENDING",vote(r,"c1","approve","first",200).get("state").asText());
        vote(r,"c1","approve","duplicate",409);
        setup.revoked.add("c1");
        vote(r,"c2","approve","second",403);
        assertTrue(frozen("alpha"));
        setup.revoked.clear();
        var applied=vote(r,"c2","approve","second",200);
        assertEquals("APPLIED",applied.get("state").asText());
        assertEquals(applied,vote(r,"c2","approve","second",200));
        assertFalse(frozen("alpha"));
        assertTrue(frozen("beta"));
    }
    @Test void renewedFreezeVoidsPendingVotes() throws Exception {
        var r=send("risk",PATH,"{}","start",200);
        vote(r,"c1","approve","first",200);
        send("risk","/v1/freeze","{}","freeze",200);
        vote(r,"c2","approve","second",409);
        var res=mvc.perform(get(PATH+"/"+r.path("id").asText()).header("Authorization","Bearer risk"))
            .andExpect(status().isOk()).andReturn();
        assertEquals("INVALIDATED",mapper.readTree(res.getResponse().getContentAsByteArray()).path("state").asText());
        assertTrue(frozen("alpha"));
    }
    @Test void expiredRequestCannotEnableDispatch() throws Exception {
        var r=send("risk",PATH,"{}","start",200);
        long old=java.time.Instant.now().getEpochSecond()-901;
        String id=r.path("id").asText();
        String d=Ledger.hash(mapper.writeValueAsString(List.of("unfreeze-v1",id,"alpha","risk","risk",old)));
        db.update("update unfreeze_request set created=?,digest=? where id=?",old,d,id);
        vote(mapper.createObjectNode().put("id",id).put("digest",d),"c1","approve","late",409);
        assertTrue(frozen("alpha"));
        assertEquals("PENDING",send("risk",PATH,"{}","replacement",200).path("state").asText());
    }
    @Test void rejectionPreservesFreeze() throws Exception {
        send("maker",PATH,"{}","bad",403);
        var r=send("risk",PATH,"{}","start",200);
        assertEquals("REJECTED",vote(r,"c1","reject","reject",200).path("state").asText());
        vote(r,"c2","approve","late",409);
        assertTrue(frozen("alpha"));
    }
}
