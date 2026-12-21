package studio.custody.core;

import com.fasterxml.jackson.databind.*;
import java.math.BigInteger;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import studio.custody.security.*;
import studio.custody.vault.VaultPort;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:proxy;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","custody.security.issuer=https://local.invalid","custody.security.audience=studio"})
@AutoConfigureMockMvc @ActiveProfiles("test") @Import(ProxyTest.Setup.class)
class ProxyTest {
 static class Provider implements VaultPort {
    long version=1;
    int submissions;
    public Balance balance(String f,String w,String n){
        return new Balance(f,w,n,BigInteger.valueOf(version==1?100:39),version,Instant.now().getEpochSecond());
    }
    public Quote quote(String f,String w,String n,String alias,BigInteger amount){
        return new Quote(f,w,n,alias,amount,"address",1,BigInteger.ONE,Instant.now().getEpochSecond()+60);
    }
    public Result createWallet(Command c){return new Result(c,"ACTIVE",null);}
    public Result submit(Command c){submissions++;throw new IllegalStateException();}
    public Result status(Command c){return new Result(c,"SETTLED",2L);}
 }
 @TestConfiguration static class Setup {
    @Bean Provider provider(){return new Provider();}
    @Bean LiveAuthority live(){return (a,t)->true;}
    @Bean DispatchAuthority dispatch(){return a->true;}
    @Bean SignatureVerifier signatures(){return r->new Signer("alpha",r.signature());}
    @Bean JwtDecoder decoder(){return token->{
        var parts=token.split("_");
        var now=Instant.now();
        var builder=Jwt.withTokenValue(token).header("alg","RS256").issuer("https://local.invalid")
            .audience(List.of("studio")).subject(parts[0]).issuedAt(now).expiresAt(now.plusSeconds(300))
            .claim("jti","test").claim("firm","alpha").claim("role",parts[0].startsWith("c")?"checker":parts[0])
            .claim("person",parts[0].equals("clone")?"maker":parts[0]);
        if(parts.length>1) builder.claim("mfa_at",now.getEpochSecond()).claim("digest",parts[1]);
        return builder.build();
    };}
 }
 @Autowired MockMvc mvc;
 @Autowired JdbcTemplate db;
 @Autowired Dispatcher worker;
 @Autowired ObjectMapper mapper;
 @Autowired Provider provider;
 String wallet,transfer,choice,challenge,id;
 @BeforeEach void init() throws Exception{
    for(String table:List.of("settlement_record","final_rejection","approval","operation","replay","policy","tenant")) db.update("delete from "+table);
    db.update("insert into tenant(firm) values('alpha')");
    db.update("insert into policy values('alpha','bitcoin','cold',80,120,4,1)");
    provider.version=1;provider.submissions=0;
    wallet=send("maker","wallets","{\"network\":\"bitcoin\"}",200).get("id").asText();
    process(wallet,"wallet");
    transfer=mapper.createObjectNode().put("wallet",wallet).put("network","bitcoin").put("destination","cold")
        .put("amount_atomic","60").toString();
 }
 void process(String id,String kind){worker.process(workerLedger.get("alpha",id,kind));}
 @Autowired Ledger workerLedger;
 JsonNode send(String token,String path,String body,int code) throws Exception{
    var result=mvc.perform(post("/v1/"+path).header("Authorization","Bearer "+token)
        .header("X-Signature",token.split("_")[0]).header("Idempotency-Key",Ledger.hash(token+body+path))
        .contentType("application/json").content(body)).andExpect(status().is(code)).andReturn();
    return mapper.readTree(result.getResponse().getContentAsByteArray());
 }
 void ready() throws Exception{
    var op=send("maker","transfers",transfer,200);
    assertEquals(op,send("maker","transfers",transfer,200));
    id=op.get("id").asText();
    var digest=op.get("digest").asText();
    choice=mapper.createObjectNode().put("digest",digest).put("decision","approve").toString();
    challenge="_"+Ledger.hash(mapper.writeValueAsString(List.of("custody-decision-v1",digest,"approve")));
    var path="transfers/"+id+"/decisions";
    send("clone"+challenge,path,choice,403);
    send("c1"+challenge,path,choice,200);
    assertEquals("READY",send("c2"+challenge,path,choice,200).get("state").asText());
 }
 String changeAmount(String input) throws Exception {
    return ((com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(input))
        .put("amount_atomic","40").toString();
 }
 @Test void onlyAmountChanges() throws Exception {
    var body=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(transfer);
    String fixed="51171f25cb0d4eaf8322607f62987ad6";
    body.put("wallet",fixed);
    var changed=mapper.readTree(changeAmount(body.toString()));
    assertEquals(fixed,changed.get("wallet").textValue());
    assertEquals("40",changed.get("amount_atomic").textValue());
 }
 @RepeatedTest(20) void lostReplyNeverResubmits() throws Exception{
    ready();
    var blocked=send("maker","transfers",changeAmount(transfer),409);
    assertEquals("INSUFFICIENT",blocked.path("error").asText());
    assertThrows(IllegalStateException.class,()->process(id,"transfer"));
    process(id,"transfer");
    assertEquals(1,provider.submissions);
    assertEquals("SETTLED",workerLedger.get("alpha",id,"transfer").state());
    var url="/v1/wallets/"+wallet+"/balance";
    mvc.perform(get(url).header("Authorization","Bearer reader")).andExpect(status().is(503));
    provider.version=2;
    mvc.perform(get(url).header("Authorization","Bearer reader")).andExpect(status().isOk());
 }
 @Test void tamperingBlocked() throws Exception{
    ready();
    db.update("update operation set amount=1 where id=?",id);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->process(id,"transfer"));
    assertEquals(0,provider.submissions);
 }
 Dispatcher after(long seconds){
    var l=workerLedger;
    return new Dispatcher(new Ledger(l.db,l.tx,l.json,
        java.time.Clock.offset(l.clock,java.time.Duration.ofSeconds(seconds)),l.ports,l.archive),null);
 }
 @Test void maintenanceCannotSubmitWhenClockRollsBack() throws Exception{
    ready();
    var candidate=workerLedger.get("alpha",id,"transfer");
    assertTrue(candidate.created()<=workerLedger.now()+901-900);
    after(0).expireOnly(candidate);
    assertEquals("READY",workerLedger.get("alpha",id,"transfer").state());
    assertEquals(0,provider.submissions);
 }
 @Test void unknownQueuePagesWithoutSkippingOldCases() throws Exception{
    for(int i=1;i<=101;i++){
        String ref=String.format("%032x",i);
        db.update("""
            insert into operation(id,firm,kind,network,wallet,maker,person,state,amount,fee,digest,payload,created)
            values(?,'alpha','transfer','bitcoin',?,'maker','maker','UNKNOWN',1,1,?,'{}',1)
            """,ref,wallet,"0".repeat(64));
    }
    var first=mvc.perform(get("/v1/reconciliations").header("Authorization","Bearer risk"))
        .andExpect(status().isOk()).andReturn();
    var page=mapper.readTree(first.getResponse().getContentAsByteArray());
    assertEquals(100,page.size());
    var rest=mvc.perform(get("/v1/reconciliations").param("afterId",String.format("%032x",100))
        .header("Authorization","Bearer risk")).andExpect(status().isOk()).andReturn();
    assertEquals(1,mapper.readTree(rest.getResponse().getContentAsByteArray()).size());
 }
 @Test void maintenanceWorksWithDispatchOff() throws Exception{
    ready();
    String pending=send("maker","transfers",((com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(transfer)).put("amount_atomic","20").toString(),200).get("id").textValue();
    var off=after(901);
    assertFalse(off.enabled);
    off.expire();
    for(String ref:List.of(id,pending)) assertEquals("EXPIRED",workerLedger.get("alpha",ref,"transfer").state());
    assertEquals(0,provider.submissions);
    var b=provider.balance("alpha",wallet,"bitcoin");
    assertEquals(BigInteger.valueOf(100),workerLedger.available(workerLedger.get("alpha",wallet,"wallet"),b));
 }
 @Test void noTimeoutReleaseAndOnlyBoundFinalNonExecution() throws Exception{
    ready();
    var ready=workerLedger.get("alpha",id,"transfer");
    assertThrows(IllegalStateException.class,()->worker.process(ready));
    after(90000).expire();
    var unknown=workerLedger.get("alpha",id,"transfer");
    assertEquals("UNKNOWN",unknown.state());
    var cmd=unknown.command();
    var valid=new VaultPort.FinalRejection(cmd.digest(),Ledger.hash("retained-provider-record"),1);
    var rejection=new VaultPort.Result(cmd,"REJECTED",null,valid);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->worker.finish(ready,rejection));
    for(var invalid:List.of(new VaultPort.Result(cmd,"REJECTED",null),
        new VaultPort.Result(cmd,"REJECTED",1L,valid),
        new VaultPort.Result(cmd,"SETTLED",2L,valid),
        new VaultPort.Result(cmd,"REJECTED",null,new VaultPort.FinalRejection("other",valid.evidenceDigest(),1)),
        new VaultPort.Result(cmd,"REJECTED",null,new VaultPort.FinalRejection(cmd.digest(),valid.evidenceDigest(),0)))){
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->worker.finish(unknown,invalid));
    }
    var w=workerLedger.get("alpha",wallet,"wallet");
    var b=provider.balance("alpha",wallet,"bitcoin");
    assertEquals(BigInteger.valueOf(39),workerLedger.available(w,b));
    worker.finish(unknown,rejection);
    worker.finish(unknown,rejection);
    assertEquals("REJECTED",workerLedger.get("alpha",id,"transfer").state());
    assertEquals(1,db.queryForObject("select count(*) from final_rejection where operation_id=?",Integer.class,id));
    assertEquals(BigInteger.valueOf(100),workerLedger.available(w,b));
    assertEquals(1,provider.submissions);
 }
 @Test void frozen() throws Exception{
    ready();
    send("risk","freeze","{}",200);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->process(id,"transfer"));
    assertEquals(0,provider.submissions);
 }
}
