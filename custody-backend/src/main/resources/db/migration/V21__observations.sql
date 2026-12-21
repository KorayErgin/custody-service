-- Provisioned by independent collection jobs. The application role can only read.
CREATE TABLE custody_close (
 wallet VARCHAR(32) NOT NULL REFERENCES book_scope(wallet), business_day DATE NOT NULL,
 source_name VARCHAR(12) NOT NULL CHECK(source_name IN ('PLATFORM','CHAIN')),
 cut_version BIGINT NOT NULL, units NUMERIC(36,0) NOT NULL CHECK(units>=0),
 evidence_digest VARCHAR(64) NOT NULL UNIQUE, PRIMARY KEY(wallet,business_day,source_name)
);
CREATE TABLE chain_observation (
 firm VARCHAR(128) NOT NULL, operation_id VARCHAR(32) PRIMARY KEY,
 tx_hash VARCHAR(192) NOT NULL, block_height BIGINT, confirmations BIGINT CHECK(confirmations>=0),
 finality VARCHAR(32) NOT NULL CHECK(finality IN ('PENDING','CONFIRMED','FINAL','REORG','FAILED')),
 observed_at BIGINT NOT NULL, FOREIGN KEY(firm,operation_id) REFERENCES operation(firm,id)
);
CREATE TABLE system_observation (
 firm VARCHAR(128) REFERENCES tenant, component VARCHAR(64) NOT NULL,
 metric VARCHAR(64) NOT NULL, reading NUMERIC(36,6) NOT NULL, unit VARCHAR(24) NOT NULL,
 status VARCHAR(16) NOT NULL CHECK(status IN ('OK','WARNING','ERROR','UNKNOWN')),
 observed_at BIGINT NOT NULL, ttl_seconds INT NOT NULL CHECK(ttl_seconds BETWEEN 1 AND 86400),
 PRIMARY KEY(firm,component,metric)
);
CREATE TABLE custody_close_required (
 wallet VARCHAR(32) PRIMARY KEY REFERENCES book_scope(wallet), start_day DATE NOT NULL
);
