package studio.custody.vault;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static studio.custody.vault.Ripple143PolicyReader.*;

/** Schema fragments projected from official 1.43 GETs, after the trusted transport. No live credentials. */
class Ripple143PolicyReaderTest implements TrustedReads {
    private static final UUID D=uuid(1),R=uuid(2),I=uuid(3),P=uuid(4),U=uuid(5),OTHER=uuid(6);
    private static UUID uuid(int n){return new UUID(0,n);}
    private static final String BASE="/v1/domains/"+D, INTENT=BASE+"/intents/"+I;
    private final ObjectMapper json=new ObjectMapper();
    private final Clock clock=Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"),ZoneOffset.UTC);
    private final VaultPort.Command command=new VaultPort.Command("fixture","operation","bitcoin","digest","private");
    private final Ripple143PolicyReader reader=new Ripple143PolicyReader(this,clock);
    private final Map<String,JsonNode> fixtures=new HashMap<>();
    private final List<String> calls=new ArrayList<>();
    private ObjectNode request,state,policy;
    private boolean mutate;

    public Binding binding(VaultPort.Command c){
        assertEquals(command,c);
        return new Binding(D,R,Set.of(D));
    }
    public JsonNode verifiedGet(Binding binding,String path){
        assertTrue(fixtures.containsKey(path),path);
        if(mutate && path.equals(INTENT) && calls.contains(INTENT))state.put("status","Executed");
        calls.add(path);
        return fixtures.get(path);
    }
    ObjectNode envelope(String path,UUID id){
        ObjectNode root=json.createObjectNode().put("signature","fixture").put("signingKey","fixture");
        fixtures.put(path,root);
        return root.putObject("data").put("id",id.toString());
    }
    @BeforeEach void arrange() throws Exception {
        request=json.createObjectNode().put("id",R.toString()).put("status","Succeeded");
        request.putObject("requester").put("subject","isolated-test");
        request.putArray("history");
        request.put("lastModifiedAt","2025-12-31T23:59:58Z");
        request.putObject("intent").put("domainId",D.toString()).put("id",I.toString());
        fixtures.put(BASE+"/requests/"+R,request);
        ObjectNode intent=envelope(INTENT,I);
        intent.putObject("details").put("targetDomainId",D.toString());
        state=intent.putObject("state").put("status","Open");
        ObjectNode progress=state.putArray("progressPerPolicy").addObject();
        progress.putObject("policyReference").put("domainId",D.toString()).put("id",P.toString()).put("revision",2);
        ObjectNode vote=progress.putArray("stepProgress").addObject().put("state","Open")
            .putArray("decisions").addObject().put("decision","Approve").put("seenBySystemAt","2025-12-31T23:59:58Z")
            .put("rawRequest","secret").put("signature","hidden");
        vote.putObject("author").put("domainId",D.toString()).put("id",U.toString());
        policy=envelope(BASE+"/policies/"+P,P).put("domainId",D.toString());
        policy.putObject("metadata").put("revision",2);
        policy.set("workflow",json.readTree("""
            [{"type":"RoleQuorum","role":"ops","quorum":3},
             {"type":"And","left":{"type":"RoleQuorum","role":"risk","quorum":2},
              "right":{"type":"Or","left":{"type":"RoleQuorum","role":"audit","quorum":2},
              "right":{"type":"RoleQuorum","role":"admin","quorum":1}}}]
            """));
        fixtures.put(INTENT+"/remaining-users",json.valueToTree(List.of(Map.of("domainId",D,"users",List.of(uuid(7))))));
    }
    @Test void freshWorkflowReadAndAggregateCandidates(){
        var result=reader.current(command);
        assertEquals(P+"@2",result.policy());
        assertEquals("OPEN",result.state());
        assertEquals(3,result.steps().getFirst().required());
        assertEquals(new PolicyReader.Approver(D+"/"+U,"USER","APPROVED",clock.instant().getEpochSecond()-2),
            result.steps().getFirst().approvers().getFirst());
        var future=result.steps().getLast();
        assertNull(future.required());
        assertTrue(future.name().contains("(risk×2 VE (audit×2 VEYA admin×1))"));
        assertEquals("PENDING",future.state());
        assertTrue(future.approvers().isEmpty());
        assertEquals(1,result.remaining().size());
        assertFalse(result.toString().contains("secret"));
        assertFalse(result.toString().contains("hidden"));
        assertEquals(List.of(BASE+"/requests/"+R,INTENT,BASE+"/policies/"+P,INTENT+"/remaining-users",INTENT),calls);
        policy.withObject("/metadata").put("revision",3);
        assertThrows(IllegalStateException.class,()->reader.current(command));
    }
    @Test void terminalIntentDoesNotRequestCandidates(){
        state.put("status","Expired");
        assertTrue(reader.current(command).remaining().isEmpty());
        assertFalse(calls.contains(INTENT+"/remaining-users"));
    }
    @Test void processingHasNoImpliedApprovals(){
        request.remove("intent");
        request.put("status","Processing");
        assertEquals("PROCESSING",reader.current(command).state());
        assertEquals(1,calls.size());
    }
    @Test void rejectUnknownDomainBeforeReads(){
        assertThrows(IllegalStateException.class,()->new Binding(D,R,Set.of(OTHER)));
        request.withObject("/intent").put("domainId",OTHER.toString());
        assertThrows(IllegalStateException.class,()->reader.current(command));
        assertEquals(1,calls.size());
    }
    @Test void rejectForeignUsersAndMalformedQuorums(){
        fixtures.put(INTENT+"/remaining-users",json.valueToTree(List.of(Map.of("domainId",OTHER,"users",List.of(U)))));
        assertThrows(IllegalStateException.class,()->reader.current(command));
        fixtures.put(INTENT+"/remaining-users",json.createArrayNode());
        ((ObjectNode)policy.at("/workflow/0")).put("quorum",0);
        assertThrows(IllegalStateException.class,()->reader.current(command));
    }
    @Test void decisionDomainAndRejectionAreChecked(){
        ObjectNode vote=(ObjectNode)state.at("/progressPerPolicy/0/stepProgress/0/decisions/0");
        vote.put("decision","Reject");
        ((ObjectNode)state.at("/progressPerPolicy/0/stepProgress/0")).put("state","Rejected");
        state.put("status","Rejected");
        var result=reader.current(command);
        assertEquals("REJECTED",result.state());
        assertEquals("REJECTED",result.steps().getFirst().approvers().getFirst().state());
        assertTrue(result.remaining().isEmpty());
        vote.withObject("/author").put("domainId",OTHER.toString());
        assertThrows(IllegalStateException.class,()->reader.current(command));
    }
    @Test void rejectOversizedWorkflows(){
        var rules=policy.putArray("workflow");
        for(int j=0;j<33;j++)rules.addObject().put("type","RoleQuorum").put("quorum",1).put("role","ops");
        assertThrows(IllegalStateException.class,()->reader.current(command));
    }
    @Test void rejectChangedIntent(){
        mutate=true;
        assertThrows(IllegalStateException.class,()->reader.current(command));
    }
    @Test void openWithoutProgress(){
        state.remove("progressPerPolicy");
        var snapshot=reader.current(command);
        assertEquals("OPEN",snapshot.state());
        assertEquals(1,snapshot.remaining().size(),"eligible user in fixture");
    }
}
