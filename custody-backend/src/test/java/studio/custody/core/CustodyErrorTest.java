package studio.custody.core;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

class CustodyErrorTest {
    @Test void catalogAndRunbookAgree() throws Exception {
        var lines=Files.readAllLines(Path.of("ops/errors.md"));
        var rows=lines.stream().filter(line->line.matches("^\\| [A-Z_]+ \\|.*")).toList();
        assertEquals(CustodyError.values().length,rows.size());
        int warnings=lines.indexOf("## Kesici olmayan");
        assertTrue(warnings>0);
        for(var code:CustodyError.values()){
            assertSame(code,CustodyError.of(code.name()));
            var body=code.body();
            String prefix="| "+code.name()+" | "+body.scope()+" | "+body.action()+" | ";
            var row=rows.stream().filter(text->text.startsWith(prefix)).findFirst().orElseThrow();
            assertEquals(lines.indexOf(row)<warnings,body.blocking());
            assertEquals(body.action().equals("BACKOFF"),body.retryable());
        }
    }

    @Test void ambiguousResultsNeverRecommendResubmission(){
        for(String code:Set.of("INTENT_UNKNOWN","INTENT_UNCONFIRMED","UNKNOWN","UNCONFIRMED","UNBOUND_RESULT")){
            var body=CustodyError.of(code).body();
            assertTrue(body.blocking());
            assertFalse(body.retryable());
            assertEquals("RECONCILE",body.action());
        }
        assertFalse(CustodyError.NODE_LAG_WARNING.blocking());
        assertFalse(CustodyError.BALANCE_STALE.blocking());
        assertTrue(CustodyError.NODE_UNSYNCED.blocking());
        assertTrue(CustodyError.BALANCE_UNVERIFIED.blocking());
    }

    @Test void unknownErrorsAndWarningsCannotBecomeUntrustedHttpMessages(){
        var advice=new ErrorAdvice();
        for(var e:new Exception[]{
            CustodyError.exception(403,"NODE_LAG_WARNING"),
            CustodyError.exception(409,"provider detail secret"),
            new ResponseStatusException(HttpStatus.BAD_REQUEST,"tenant detail secret"),
            new RuntimeException("secret")}) {
            var response=advice.handle(e);
            assertEquals(500,response.getStatusCode().value());
            assertEquals(CustodyError.INTERNAL.body(),response.getBody());
        }
    }

    @RestController class Fixture {
        @PostMapping("/test-errors") String post(@RequestBody java.util.Map<String,String> body){
            throw CustodyError.exception(409,"LIMIT");
        }
    }
    @Test void mvcErrorsExposeOnlyCatalogFields() throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(new Fixture()).setControllerAdvice(new ErrorAdvice()).build();
        mvc.perform(post("/test-errors").contentType("application/json").content("{"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_JSON"));
        mvc.perform(post("/test-errors").contentType("application/json").content("{}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("LIMIT"))
            .andExpect(jsonPath("$.blocking").value(true)).andExpect(jsonPath("$.retryable").value(false))
            .andExpect(jsonPath("$.scope").value("OPERATION")).andExpect(jsonPath("$.action").value("REVIEW"));
    }
}
