package studio.custody;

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
 "custody.bridge.queue=proxy.test","custody.bridge.topic=platform.all",
 "custody.bridge.domains=89b7a138-b12c-4db0-b099-d16529accc03"})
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
 static byte[] body(long id,long seq,String type){
  return """
     { "domainId":"89b7a138-b12c-4db0-b099-d16529accc03", "payload":{"type":"%s","id":"%s"},
       "id":"%s", "sequenceNumber":%d, "savedAt":"2026-10-05T00:00:00Z", "extra":"İşlem" }
     """.formatted(type,new UUID(2,id),new UUID(1,id),seq).getBytes(java.nio.charset.StandardCharsets.UTF_8);
 }
 @Test void bridge() {
  long n=System.currentTimeMillis();
  var a=body(n,n,"AccountCreated");
  var b=body(n+1,n+1,"TransferUpdated");
  try(var client=new KafkaConsumer<String,byte[]>(Map.of("bootstrap.servers","127.0.0.1:39092",
       "group.id",UUID.randomUUID().toString(),"auto.offset.reset","earliest"),
       new StringDeserializer(),new ByteArrayDeserializer())) {
   client.subscribe(List.of("platform.all"));
   for(byte[] raw:List.of(a,a,b)) rabbit.send("","proxy.test",new Message(raw));
   List<byte[]> got=new ArrayList<>();
   long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
   boolean observing=false;
   while(System.nanoTime()<deadline){
    client.poll(Duration.ofMillis(250)).forEach(r->{
     if(Arrays.equals(a,r.value()) || Arrays.equals(b,r.value())) {
      assertEquals("platform.all",r.topic());
      assertEquals("89b7a138-b12c-4db0-b099-d16529accc03",r.key());
      got.add(r.value());
     }
    });
    if(got.size()>2) fail("Unexpected duplicate during observation");
    if(got.size()==2 && !observing){
     observing=true;
     deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
    }
   }
   assertEquals(2,got.size());
   assertArrayEquals(a,got.get(0));
   assertArrayEquals(b,got.get(1));
   assertEquals(2,db.queryForObject("select count(*) from bridge_inbox where seq in (?,?)",Integer.class,n,n+1));
  }
 }
}
