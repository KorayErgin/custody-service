CREATE TABLE final_rejection (
 operation_id VARCHAR(32) PRIMARY KEY REFERENCES operation(id),
 command_digest CHAR(64) NOT NULL,
 evidence_digest CHAR(64) NOT NULL UNIQUE,
 balance_version BIGINT NOT NULL,
 recorded_at BIGINT NOT NULL
);
CREATE INDEX operation_expiration ON operation(state,created,dispatched);
CREATE INDEX operation_manual ON operation(firm,state,dispatched);
CREATE INDEX operation_behavior ON operation(firm,network,maker,created);
