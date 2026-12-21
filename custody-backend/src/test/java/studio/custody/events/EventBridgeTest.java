package studio.custody.events;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.junit.jupiter.api.Assertions.*;

class EventBridgeTest {
    private static final String DOMAIN = "89b7a138-b12c-4db0-b099-d16529accc03";
    private static final String TOPIC = "platform.all";
    private EventBridge bridge;
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager tx;

    @BeforeEach
    void setup() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V1__proxy.sql"),
            new ClassPathResource("db/migration/V2__events.sql"),
            new ClassPathResource("db/migration/V3__projection.sql"),
            new ClassPathResource("db/migration/V6__vault_references.sql"),
            new ClassPathResource("db/migration/V17__platforms.sql")).execute(ds);
        jdbc=new JdbcTemplate(ds);
        tx=new DataSourceTransactionManager(ds);
        bridge=at(1000);
    }

    EventBridge at(long millis) {
        return new EventBridge(jdbc,tx,Clock.fixed(Instant.ofEpochMilli(millis),ZoneOffset.UTC),DOMAIN,TOPIC);
    }

    static byte[] body(long id, long seq, String kind) {
        return ("""
                { "domainId":"%s", "payload":{"type":"%s", "id":"%s"},
                  "id":"%s", "sequenceNumber":%d, "savedAt":"2026-10-05T00:00:00Z", "extra":"İşlem" }
                """).formatted(DOMAIN,kind,new UUID(2,id),new UUID(1,id),seq).getBytes(StandardCharsets.UTF_8);
    }

    int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM "+table,Integer.class);
    }

    @Test void noDefaultRouteAndNoCrossPlatformRetry() {
        var isolated=new EventBridge(jdbc,tx,Clock.systemUTC(),DOMAIN,TOPIC,true);
        var raw=body(1,1,"AccountCreated");
        jdbc.update("insert into tenant(firm) values('one'),('two')");
        assertEquals(EventBridge.Result.QUARANTINED,isolated.ingest(raw));
        jdbc.update("insert into vault_domain(domain_id,firm) values(?,'one')",DOMAIN);
        assertEquals(EventBridge.Result.QUARANTINED,isolated.ingest(raw));
        jdbc.update("insert into platform_topic(firm,topic) values('one','__consumer_offsets')");
        assertEquals(EventBridge.Result.QUARANTINED,isolated.ingest(raw));
        assertEquals(0,count("bridge_effect"));
        jdbc.update("update platform_topic set topic='one.all'");
        assertThrows(DataAccessException.class,()->jdbc.update("insert into platform_topic(firm,topic) values('two','one.all')"));
        assertEquals(EventBridge.Result.STORED,isolated.ingest(raw));
        assertEquals(0,isolated.publish((topic,key,bytes)->{throw new TimeoutException();}));
        assertThrows(DataAccessException.class,()->jdbc.update("update vault_domain set firm='two'"));
        assertThrows(DataAccessException.class,()->jdbc.update("update platform_topic set topic='two.all'"));
        jdbc.update("update bridge_outbox set due_ms=0");
        var legacy=new EventBridge(jdbc,tx,Clock.systemUTC(),DOMAIN,"one.all",false);
        assertEquals(0,legacy.publish((topic,key,bytes)->fail()));
        assertEquals(1,isolated.publish((topic,key,bytes)->{
            assertEquals("one.all",topic);
            assertArrayEquals(raw,bytes);
        }));
    }

    @Test void legacyAndMismatchedBodiesAreNeverSentByIsolatedRelay() {
        var isolated=new EventBridge(jdbc,tx,Clock.systemUTC(),DOMAIN,TOPIC,true);
        jdbc.update("insert into tenant(firm) values('one')");
        jdbc.update("insert into vault_domain(domain_id,firm) values(?,'one')",DOMAIN);
        jdbc.update("insert into platform_topic(firm,topic) values('one',?)",TOPIC);
        assertEquals(EventBridge.Result.STORED,bridge.ingest(body(1,1,"AccountCreated")));
        assertEquals(0,isolated.publish((topic,key,bytes)->fail()));
        jdbc.update("update bridge_outbox set route_firm='one'");
        var changed=new String(body(1,1,"AccountCreated"),StandardCharsets.UTF_8).replace(DOMAIN,new UUID(1,2).toString());
        jdbc.update("update bridge_inbox set raw_body=?",changed.getBytes(StandardCharsets.UTF_8));
        assertEquals(0,isolated.publish((topic,key,bytes)->fail()));
    }

    @Test void oneTopicUnmodifiedBytesAndDistinctEffects() {
        byte[] a=body(1,10,"AccountCreated"), b=body(2,22,"TransferUpdated");
        assertEquals(EventBridge.Result.STORED,bridge.ingest(a));
        assertEquals(EventBridge.Result.STORED,bridge.ingest(b));
        assertEquals(EventBridge.Result.DUPLICATE,bridge.ingest(a));
        assertEquals(2,count("bridge_effect"));
        assertEquals(List.of("RECONCILE_TRANSFER","REFRESH_ACCOUNT"),
                jdbc.queryForList("SELECT action_code FROM bridge_effect ORDER BY action_code",String.class));
        List<byte[]> sent=new ArrayList<>();
        EventBridge.Sender sink=(topic,key,bytes)->{
            assertEquals(TOPIC,topic);
            assertEquals(DOMAIN,key);
            sent.add(bytes);
        };
        assertEquals(1,bridge.publish(sink));
        assertEquals(1,bridge.publish(sink));
        assertEquals(0,bridge.publish(sink));
        assertArrayEquals(a,sent.get(0));
        assertArrayEquals(b,sent.get(1));
    }

    @Test void reviewIsDomainScopedAndAtomic(){
        jdbc.update("insert into tenant(firm) values('one'),('two')");
        jdbc.update("insert into vault_domain(domain_id,firm) values(?,?)",DOMAIN,"one");
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        var msg=mapper.createObjectNode().put("domainId",DOMAIN).put("id",new UUID(0,2).toString())
            .put("sequenceNumber",5).put("savedAt","2026-12-21T00:00:00Z");
        msg.putObject("payload").put("type","QuarantineApplied").put("transferId",new UUID(0,3).toString());
        var raw=msg.toString().getBytes(StandardCharsets.UTF_8);
        assertEquals(EventBridge.Result.STORED,bridge.ingest(raw));
        assertEquals(EventBridge.Result.DUPLICATE,bridge.ingest(raw));
        assertEquals("one",jdbc.queryForObject("select firm from audit_event",String.class));
        assertEquals("REVIEW_QUARANTINE",jdbc.queryForObject("select action_code from audit_event",String.class));
        assertEquals(1,bridge.publish((topic,key,bytes)->assertArrayEquals(raw,bytes)));
    }

    @Test void retryKeepsHeadAndBytesAcrossRestart() {
        byte[] a=body(1,10,"IntentExecuted"), b=body(2,11,"AccountUpdated");
        bridge.ingest(a);
        bridge.ingest(b);
        assertEquals(0,bridge.publish((topic,key,raw)->{throw new TimeoutException();}));
        assertEquals(0,at(1999).publish((topic,key,raw)->fail("retry too early")));
        assertEquals(1,at(2000).publish((topic,key,raw)->assertArrayEquals(a,raw)));
        assertEquals(1,at(2000).publish((topic,key,raw)->assertArrayEquals(b,raw)));
        assertEquals(0,at(2001).publish((topic,key,raw)->fail("unexpected resend")));
    }

    @Test void invalidConflictAndCrossDomainQuarantined() {
        byte[] first=body(1,10,"IntentExecuted");
        String text=new String(first,StandardCharsets.UTF_8);
        bridge.ingest(first);
        for (byte[] bad:List.of(body(1,10,"IntentClosed"),body(2,10,"AccountUpdated"),
                body(4,11,"FutureType"),
                text.replace(DOMAIN,UUID.randomUUID().toString()).getBytes(StandardCharsets.UTF_8),
                text.replace("IntentExecuted","TransactionCreated").getBytes(StandardCharsets.UTF_8),
                text.replace("\"sequenceNumber\":10","\"sequenceNumber\":10,\"sequenceNumber\":10").getBytes(StandardCharsets.UTF_8),
                new byte[]{-1,-1},new byte[]{})) {
            assertEquals(EventBridge.Result.QUARANTINED,bridge.ingest(bad));
        }
        assertEquals(8,count("bridge_quarantine"));
        assertEquals(1,count("bridge_inbox"));
        assertEquals(1,count("bridge_outbox"));
        assertEquals(1,count("bridge_effect"));
    }

    @Test void lateUniqueIsDelivered(){
        bridge.ingest(body(1,10,"IntentExecuted"));
        bridge.publish((topic,key,raw)->{});
        var late=body(3,9,"IntentUpdated");
        assertEquals(EventBridge.Result.STORED,bridge.ingest(late));
        assertEquals(1,bridge.publish((topic,key,raw)->assertArrayEquals(late,raw)));
    }

    @Test void noPartialAdmissionIfLastWriteFails() {
        jdbc.execute("DROP TABLE bridge_outbox");
        assertThrows(DataAccessException.class,()->bridge.ingest(body(1,1,"TransferUpdated")));
        assertEquals(0,count("bridge_inbox"));
        assertEquals(0,count("bridge_effect"));
    }

    @Test void concurrentInboxRedelivery() throws Exception {
        byte[] b=body(1,10,"IntentExecuted");
        try (var pool=Executors.newFixedThreadPool(4)) {
            var tasks=new ArrayList<java.util.concurrent.Future<EventBridge.Result>>();
            for (int i=0;i<12;i++) tasks.add(pool.submit(()->bridge.ingest(b)));
            int inserted=0;
            for (var f:tasks) if (f.get(5,TimeUnit.SECONDS)==EventBridge.Result.STORED) inserted++;
            assertEquals(1,inserted);
        }
        assertEquals(1,count("bridge_effect"));
        assertEquals(1,count("bridge_outbox"));
        assertEquals(0,count("bridge_quarantine"));
    }
    @Test void allReferenceEventTypesPreserveTheEnvelope() throws Exception {
        referenceEvents(null);
    }
    void referenceEvents(java.nio.file.Path sampleDir) throws Exception {
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        try (var in=new ClassPathResource("vault-1.43.11.json").getInputStream()) {
            var kinds=mapper.readTree(in).path("events");
            assertEquals(39,kinds.size());
            int n=0;
            for (var kind:kinds) {
                String type=kind.textValue();
                n++;
                var root=mapper.readTree(body(n,n,type));
                var payload=(com.fasterxml.jackson.databind.node.ObjectNode)root.path("payload");
                var account=mapper.createObjectNode().put("id",new UUID(7,n).toString()).put("domainId",DOMAIN);
                switch (type) {
                    case "GenesisSucceeded" -> {
                        payload.remove("id");
                        payload.put("messagingPublicKey","Yg==").put("apiPublicKey","YQ==");
                    }
                    case "TrustedPublicKeyAdded","TrustedPublicKeyUpdated" -> {
                        payload.remove("id");
                        payload.put("publicKey","YQ==").put("signingPurpose","ApiSignatures");
                    }
                    case "SystemPropertySet" -> payload.put("id","ANTI_REWIND_MODE");
                    case "DomainCreated" -> payload.put("parentId",DOMAIN);
                    case "AddressCreated" -> payload.set("accountReference",account);
                    case "BalancesUpdated" -> {
                        payload.remove("id");
                        payload.set("accountReference",account);
                        payload.putArray("tickerIds").add(new UUID(3,n).toString());
                    }
                    case "TransactionCreated" -> payload.putArray("senderReferences").add(account);
                    case "TransactionDetected","TransactionUpdated" -> payload.putArray("accountReferences").add(account);
                    case "ComplianceConfigurationUpdated" -> {
                        payload.remove("id");
                        payload.set("accountReference",account);
                        payload.put("skipQuarantineFrom","None").put("revision",n);
                    }
                    case "QuarantineApplied","QuarantineSkipped" -> payload.set("transferId",payload.remove("id"));
                    default -> { }
                }
                byte[] raw=mapper.writeValueAsBytes(root);
                if(sampleDir!=null)java.nio.file.Files.write(sampleDir.resolve(type+".json"),raw);
                assertEquals(EventBridge.Result.STORED,bridge.ingest(raw),type);
                if(type.equals("AddressCreated")) assertEquals(account.path("id").asText(),
                    jdbc.queryForObject("select entity_ref from bridge_effect where event_id=?",String.class,root.path("id").asText()));
                if(type.equals("TransferUpdated")) assertEquals(n,jdbc.queryForObject(
                    "select last_seq from bridge_projection where action_code='RECONCILE_TRANSFER'",Integer.class));
                assertEquals(1,bridge.publish((topic,key,data)->{
                    assertEquals(TOPIC,topic);
                    assertArrayEquals(raw,data);
                }),type);
            }
            assertEquals(39,count("bridge_effect"));
        }
    }
}
