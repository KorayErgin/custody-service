CREATE TABLE ops_alert_gate(id INT PRIMARY KEY);
INSERT INTO ops_alert_gate VALUES(1);
CREATE TABLE ops_alert(
    id VARCHAR(32) PRIMARY KEY,
    source_key VARCHAR(128) NOT NULL UNIQUE,
    firm VARCHAR(128),
    code VARCHAR(64) NOT NULL,
    ref VARCHAR(64),
    created BIGINT NOT NULL,
    logged_at BIGINT,
    acked_at BIGINT
);
CREATE INDEX ops_alert_open ON ops_alert(firm,acked_at,created,id);
CREATE INDEX ops_alert_log ON ops_alert(logged_at,created,id);
CREATE INDEX ops_audit_type ON audit_event(action_code,seq);
