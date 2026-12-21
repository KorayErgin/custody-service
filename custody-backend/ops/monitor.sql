-- Run as a dedicated read-only monitoring role. Aggregate counts only.
BEGIN READ ONLY;
SELECT state,count(*) AS operations,
       extract(epoch FROM now())::bigint-min(created) AS oldest_age_seconds
  FROM operation WHERE state IN ('UNKNOWN','PENDING','READY') GROUP BY state;
SELECT count(*) AS unarchived,extract(epoch FROM now())::bigint-min(e.ts) AS oldest_age_seconds
  FROM audit_event e LEFT JOIN audit_receipt r USING(seq) WHERE r.seq IS NULL;
SELECT action_code,reason,count(*) AS events_last_hour FROM audit_event
 WHERE ts>=extract(epoch FROM now())::bigint-3600 AND action_code IN ('BLOCKED','DENIED','FROZEN','HELD')
 GROUP BY action_code,reason;
SELECT count(*) AS unsent, max(attempts) AS highest_attempts,
       extract(epoch FROM now())::bigint-min(i.received_ms)/1000 AS oldest_age_seconds
  FROM bridge_outbox o JOIN bridge_inbox i USING(domain_id,event_id) WHERE o.sent_ms IS NULL;
SELECT reason,count(*) AS quarantined_last_hour FROM bridge_quarantine
 WHERE received_ms>=(extract(epoch FROM now())::bigint-3600)*1000 GROUP BY reason;
SELECT code,count(*) AS open_alerts,extract(epoch FROM now())::bigint-min(created) AS oldest_age_seconds FROM ops_alert WHERE acked_at IS NULL GROUP BY code;
SELECT count(*) AS pending_unfreeze FROM unfreeze_request WHERE state='PENDING' AND created>extract(epoch FROM now())::bigint-900;
SELECT count(*) AS pending_siem, max(d.attempts) AS max_attempts,
       extract(epoch FROM now())::bigint-min(a.created) AS oldest_seconds
 FROM ops_alert a LEFT JOIN siem_delivery d ON a.id=d.alert_id WHERE d.delivered_at IS NULL;
SELECT reason,count(*) FROM (SELECT DISTINCT ON (wallet) reason FROM book_result
 ORDER BY wallet,business_day DESC) latest GROUP BY reason;
COMMIT;
