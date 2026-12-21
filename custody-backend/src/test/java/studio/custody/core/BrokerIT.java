package studio.custody.core;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import com.rabbitmq.client.ConnectionFactory;
import org.springframework.test.context.ContextConfiguration;
import java.util.*;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.*;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={
 "spring.datasource.url=jdbc:postgresql://127.0.0.1:35432/postgres",
 "spring.datasource.username=postgres","spring.datasource.password=${TEST_PASSWORD}",
 "spring.rabbitmq.host=127.0.0.1","spring.rabbitmq.port=35672",
 "spring.rabbitmq.username=test","spring.rabbitmq.password=${TEST_PASSWORD}",
 "spring.kafka.bootstrap-servers=127.0.0.1:39092","custody.bridge.enabled=true",
 "custody.bridge.queue=proxy.test","custody.bridge.isolated=true",
 "custody.bridge.domains=89b7a138-b12c-4db0-b099-d16529accc03,89b7a138-b12c-4db0-b099-d16529accc04,89b7a138-b12c-4db0-b099-d16529accc05"})
@Import(BrokerIT.Setup.class)
@ContextConfiguration(initializers=BrokerIT.Readiness.class)
class BrokerIT {
 // A forwarded Docker port or Erlang ping alone cannot prove AMQP readiness.
 static final class Readiness implements ApplicationContextInitializer<ConfigurableApplicationContext> {
  @Override public void initialize(ConfigurableApplicationContext context) {
   ConnectionFactory factory=new ConnectionFactory();
   factory.setHost("127.0.0.1");
   factory.setPort(35672);
   factory.setUsername("test");
   factory.setPassword(context.getEnvironment().getRequiredProperty("TEST_PASSWORD"));
   factory.setAutomaticRecoveryEnabled(false);
   factory.setConnectionTimeout(2000);
   factory.setHandshakeTimeout(3000);
   factory.setChannelRpcTimeout(3000);
   long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);
   do {
    try(var connection=factory.newConnection(); var channel=connection.createChannel()){
     channel.queueDeclare(context.getEnvironment().getRequiredProperty("custody.bridge.queue"),true,false,false,null);
     return;
    } catch(java.io.IOException | java.util.concurrent.TimeoutException unavailable){
     try { Thread.sleep(500); }
     catch(InterruptedException interrupted){
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted waiting for test AMQP",interrupted);
     }
    }
   } while(System.nanoTime()<deadline);
   throw new IllegalStateException("Test AMQP did not accept authenticated queue declaration within timeout");
  }
 }

 @TestConfiguration static class Setup {
  @Bean org.springframework.amqp.core.Queue queue(){return new org.springframework.amqp.core.Queue("proxy.test");}
 }
 @Autowired RabbitTemplate rabbit;
 @Autowired JdbcTemplate db;
 @Autowired Ledger ledger;
 @Test void simultaneousRequests() throws Exception {
  String f=UUID.randomUUID().toString();
  db.update("insert into tenant(firm) values(?)",f);
  db.update("insert into policy values(?,'bitcoin','alias',100,100,1,1)",f);
  var a=new studio.custody.security.Actor(f,"maker","maker","person");
  var body=ledger.json.createObjectNode().put("network","bitcoin");
  try(var pool=java.util.concurrent.Executors.newFixedThreadPool(8)){
   var start=new java.util.concurrent.CyclicBarrier(8);
   var jobs=new ArrayList<java.util.concurrent.Future<String>>();
   for(int i=0;i<8;i++) jobs.add(pool.submit(()->{
    start.await(10,java.util.concurrent.TimeUnit.SECONDS);
    return ledger.write(a,"same-request-key","wallet",body,()->ledger.prepare(a,body,false)).path("id").textValue();
   }));
   var ids=new HashSet<String>();
   for(var j:jobs) ids.add(j.get(15,java.util.concurrent.TimeUnit.SECONDS));
   assertEquals(1,ids.size());
   assertEquals(1,db.queryForObject("select count(*) from operation where firm=?",Integer.class,f));
  }
 }
 private static final String DOMAIN="89b7a138-b12c-4db0-b099-d16529accc03";
 private byte[] body(long id,long seq,String type) throws Exception {
  var root=ledger.json.createObjectNode().put("domainId",DOMAIN).put("id",new UUID(1,id).toString())
      .put("sequenceNumber",seq).put("savedAt","2026-10-05T00:00:00Z").put("extra","İşlem");
  var p=root.putObject("payload").put("type",type).put("id",new UUID(2,id).toString());
  var account=ledger.json.createObjectNode().put("domainId",DOMAIN).put("id",new UUID(3,id).toString());
  switch(type){
   case "BalancesUpdated" -> {
    p.remove("id");
    p.set("accountReference",account);
    p.putArray("tickerIds").add(new UUID(4,id).toString());
   }
   case "TransactionCreated" -> p.putArray("senderReferences").add(account);
   case "TransactionDetected","TransactionUpdated" -> p.putArray("accountReferences").add(account);
   case "QuarantineApplied","QuarantineSkipped" -> p.set("transferId",p.remove("id"));
   case "AddressCreated" -> p.set("accountReference",account);
   case "ComplianceConfigurationUpdated" -> {
    p.remove("id");
    p.set("accountReference",account);
    p.put("revision",1).put("skipQuarantineFrom","None");
   }
   case "GenesisSucceeded" -> {
    p.remove("id");
    p.put("apiPublicKey","YQ==").put("messagingPublicKey","Yg==");
   }
   case "TrustedPublicKeyAdded","TrustedPublicKeyUpdated" -> {
    p.remove("id");
    p.put("publicKey","YQ==").put("signingPurpose","ApiSignatures");
   }
   case "DomainCreated" -> p.put("parentId",new UUID(5,id).toString());
   case "SystemPropertySet" -> p.put("id","ANTI_REWIND_MODE");
  }
  return ledger.json.writerWithDefaultPrettyPrinter().writeValueAsBytes(root);
 }

 @Test void allVaultEventsKeepOriginalBytesAndQuarantineConflicts() throws Exception {
  String hot="89b7a138-b12c-4db0-b099-d16529accc04",other="89b7a138-b12c-4db0-b099-d16529accc05";
  db.update("insert into tenant(firm) values('brokerA'),('brokerB')");
  db.update("insert into vault_domain(domain_id,firm,wallet_mode) values(?,'brokerA','cold'),(?,'brokerA','hot'),(?,'brokerB','hot')",
        DOMAIN,hot,other);
  db.update("insert into platform_topic(firm,topic) values('brokerA','broker.a'),('brokerB','broker.b')");
  long n=System.currentTimeMillis();
  List<String> types;
  try(var schema=getClass().getResourceAsStream("/vault-1.43.11.json")){
   types=Arrays.asList(ledger.json.treeToValue(ledger.json.readTree(schema).required("events"),String[].class));
  }
  assertEquals(39,types.size());
  assertEquals(39,new HashSet<>(types).size());
  Map<String,String> actions;
  try(var file=getClass().getResourceAsStream("/event-actions.json")){
   actions=ledger.json.readValue(file,new com.fasterxml.jackson.core.type.TypeReference<Map<String,String>>(){});
  }
  assertEquals(new HashSet<>(types),actions.keySet());
  List<byte[]> expected=new ArrayList<>();
  for(int i=0;i<types.size();i++)expected.add(body(n+i,n+i,types.get(i)));
  var rejected=Map.of("ID_CONFLICT",body(n,n+80,"AccountUpdated"),
      "SEQUENCE_CONFLICT",body(n+81,n,"TransferUpdated"),
      "UNKNOWN_TYPE",body(n+82,n+82,"UnsupportedEvent"));
  try(var client=new KafkaConsumer<String,byte[]>(Map.of("bootstrap.servers","127.0.0.1:39092",
       "group.id",UUID.randomUUID().toString(),"auto.offset.reset","earliest"),
       new StringDeserializer(),new ByteArrayDeserializer())) {
   client.subscribe(List.of("broker.a","broker.b"));
   var first=new String(expected.getFirst(),java.nio.charset.StandardCharsets.UTF_8);
   var extra=new HashMap<String,byte[]>();
   for(var key:List.of(hot,other)){
    byte[] bytes=first.replace(DOMAIN,key).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    extra.put(key,bytes);
    rabbit.send("","proxy.test",new Message(bytes));
   }
   rabbit.send("","proxy.test",new Message(expected.getFirst()));
   for(byte[] raw:rejected.values())rabbit.send("","proxy.test",new Message(raw));
   // Replay the first envelope, then prove the queue still drains after invalid messages.
   for(byte[] raw:expected)rabbit.send("","proxy.test",new Message(raw));
   int received=0;
   long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
   while(System.nanoTime()<deadline){
    for(var r:client.poll(Duration.ofMillis(250))){
     assertEquals(other.equals(r.key())?"broker.b":"broker.a",r.topic());
     if(!DOMAIN.equals(r.key())){
      assertArrayEquals(extra.remove(r.key()),r.value());
      continue;
     }
     assertTrue(received<types.size(),"Unexpected duplicate during observation");
     assertArrayEquals(expected.get(received),r.value(),types.get(received));
     if(++received==types.size())deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
    }
   }
   assertTrue(extra.isEmpty());
   assertEquals(types.size(),received);
   assertEquals(types,db.queryForList("""
       select i.kind from bridge_inbox i
       join bridge_effect e using(domain_id,event_id)
       join bridge_outbox o using(domain_id,event_id)
       where i.domain_id=? and o.sent_ms is not null and o.topic='broker.a'
       order by i.seq
       """,String.class,DOMAIN));
   assertEquals(types.stream().map(actions::get).toList(),db.queryForList("""
       select e.action_code from bridge_inbox i join bridge_effect e using(domain_id,event_id)
       where i.domain_id=? order by i.seq
       """,String.class,DOMAIN));
   assertEquals(types.size(),db.queryForObject("select count(*) from bridge_inbox where domain_id=?",Integer.class,DOMAIN));
   rejected.forEach((reason,raw)->assertEquals(1,db.queryForObject(
       "select count(*) from bridge_quarantine where reason=? and raw_body=?",Integer.class,reason,raw),reason));
  }
 }
}
