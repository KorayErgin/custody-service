package studio.custody.events;

import java.time.Clock;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

final class EventBridge {
    enum Result { STORED, DUPLICATE, QUARANTINED }
    @FunctionalInterface interface Sender {
        void deliver(String topic, String key, byte[] bytes) throws Exception;
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Set<String> domains;
    private final String topic;
    private static final Logger LOG = LoggerFactory.getLogger(EventBridge.class);

    EventBridge(JdbcTemplate jdbc, PlatformTransactionManager tm, Clock clock, String domains, String topic) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(tm);
        this.clock = clock;
        this.domains = Arrays.stream(domains.split(",", -1)).map(String::trim)
                .map(VaultEvent::uuid).collect(Collectors.toUnmodifiableSet());
        if (!topic.matches("[A-Za-z0-9_.-]{1,249}") || topic.equals(".") || topic.equals("..")) {
            throw new IllegalArgumentException("Invalid Kafka topic");
        }
        this.topic = topic;
    }

    Result ingest(byte[] body) {
        byte[] raw = body.clone();
        return Objects.requireNonNull(tx.execute(status -> {
            VaultEvent e;
            try {
                e = VaultEvent.decode(raw, domains);
            } catch (VaultEvent.Invalid error) {
                return quarantine(error.getMessage(), raw);
            }
            // Serialize only short DB admissions, not broker I/O. Sequence gaps are allowed.
            jdbc.queryForObject("SELECT id FROM bridge_gate WHERE id=1 FOR UPDATE", Integer.class);
            var previous = jdbc.query("SELECT raw_body FROM bridge_inbox WHERE domain_id=? AND event_id=?",
                    (rs,i) -> rs.getBytes(1), e.domain(), e.id());
            if (!previous.isEmpty()) {
                return Arrays.equals(previous.getFirst(),raw) ? Result.DUPLICATE : quarantine("ID_CONFLICT",raw);
            }
            int seen = jdbc.queryForObject("SELECT count(*) FROM bridge_inbox WHERE domain_id=? AND seq=?",
                    Integer.class,e.domain(),e.sequence());
            if (seen != 0) return quarantine("SEQUENCE_CONFLICT",raw);

            jdbc.update("INSERT INTO bridge_inbox(domain_id,event_id,seq,kind,raw_body,received_ms) VALUES(?,?,?,?,?,?)",
                    e.domain(),e.id(),e.sequence(),e.type(),raw,clock.millis());
            jdbc.update("INSERT INTO bridge_effect(domain_id,event_id,action_code,entity_ref) VALUES(?,?,?,?)",
                    e.domain(),e.id(),e.action(),e.reference());
            // Track the latest local change per entity. Late events still go to Kafka.
            String entity = Objects.requireNonNullElse(e.reference(), "*");
            var latest=jdbc.queryForList("SELECT last_seq FROM bridge_projection WHERE domain_id=? AND action_code=? AND entity_key=?",
                    Long.class,e.domain(),e.action(),entity);
            if (latest.isEmpty()) {
                jdbc.update("INSERT INTO bridge_projection VALUES(?,?,?,?,?,?)",
                        e.domain(),e.action(),entity,e.sequence(),e.id(),e.action().startsWith("REVIEW_"));
            } else if (latest.getFirst()<e.sequence()) {
                jdbc.update("UPDATE bridge_projection SET last_seq=?,event_id=? WHERE domain_id=? AND action_code=? AND entity_key=?",
                        e.sequence(),e.id(),e.domain(),e.action(),entity);
            }
            EventActions.apply(jdbc,e,clock.instant().getEpochSecond());
            jdbc.update("INSERT INTO bridge_outbox(domain_id,event_id,seq,topic,attempts,due_ms) VALUES(?,?,?,?,0,0)",
                    e.domain(),e.id(),e.sequence(),topic);
            return Result.STORED;
        }));
    }

    private Result quarantine(String reason, byte[] raw) {
        jdbc.update("INSERT INTO bridge_quarantine(reason,raw_body,received_ms) VALUES(?,?,?)",
                reason,raw,clock.millis());
        LOG.warn("Vault event quarantined: {}", reason);
        return Result.QUARANTINED;
    }

    private record Pending(String id, String topic, int attempts, long due) {}

    int publish(Sender sender) {
        int count = 0;
        for (String domain : domains) {
            // Separate domain head locks prevent a backed-off event from being overtaken.
            // Keep only that outbox row locked while waiting for the bounded Kafka ack.
            if (Boolean.TRUE.equals(tx.execute(status -> deliverHead(domain,sender)))) count++;
        }
        return count;
    }

    private boolean deliverHead(String domain, Sender sender) {
        var rows=jdbc.query("""
                SELECT event_id,topic,attempts,due_ms FROM bridge_outbox
                WHERE domain_id=? AND sent_ms IS NULL ORDER BY seq LIMIT 1 FOR UPDATE
                """,(rs,i)->new Pending(rs.getString(1),rs.getString(2),rs.getInt(3),rs.getLong(4)),domain);
        if (rows.isEmpty() || rows.getFirst().due() > clock.millis()) return false;
        Pending row=rows.getFirst();
        if (!row.topic().equals(topic)) {
            LOG.error("Vault event outbox destination changed; manual review required");
            return false;
        }
        byte[] raw=jdbc.queryForObject("SELECT raw_body FROM bridge_inbox WHERE domain_id=? AND event_id=?",
                byte[].class,domain,row.id());
        Objects.requireNonNull(raw);
        try {
            sender.deliver(topic,domain,raw);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            long backoff=Math.min(60_000L, 1000L << Math.min(row.attempts(),6));
            jdbc.update("""
                    UPDATE bridge_outbox SET attempts=attempts+1,due_ms=?
                    WHERE domain_id=? AND event_id=? AND sent_ms IS NULL
                    """,clock.millis()+backoff,domain,row.id());
            LOG.warn("Kafka event delivery pending; next delay {} ms",backoff);
            return false;
        }
        int changed=jdbc.update("""
                UPDATE bridge_outbox SET sent_ms=?,attempts=attempts+1
                WHERE domain_id=? AND event_id=? AND sent_ms IS NULL
                """,clock.millis(),domain,row.id());
        if (changed!=1) throw new IllegalStateException("Outbox acknowledgement not persisted");
        return true;
    }
}
