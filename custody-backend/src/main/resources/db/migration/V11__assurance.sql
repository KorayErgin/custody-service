CREATE TABLE risk_profile (
 firm VARCHAR(128), network VARCHAR(32), revision BIGINT NOT NULL CHECK(revision>0),
 actor_max INT NOT NULL CHECK(actor_max BETWEEN 1 AND 1000),
 split_count INT NOT NULL CHECK(split_count BETWEEN 2 AND 100),
 median_multiple INT NOT NULL CHECK(median_multiple BETWEEN 2 AND 100),
 mad_multiple INT NOT NULL CHECK(mad_multiple BETWEEN 1 AND 100),
 min_samples INT NOT NULL CHECK(min_samples BETWEEN 5 AND 51),
 protect_destination BOOLEAN NOT NULL, PRIMARY KEY(firm,network),
 FOREIGN KEY(firm,network) REFERENCES policy(firm,network)
);
CREATE TABLE siem_delivery (
 alert_id VARCHAR(32) PRIMARY KEY REFERENCES ops_alert(id), attempts INT NOT NULL,
 retry_at BIGINT NOT NULL, lease VARCHAR(36), delivered_at BIGINT, last_error VARCHAR(32)
);
CREATE INDEX siem_retry ON siem_delivery(delivered_at,retry_at);
CREATE TABLE settlement_record (
 operation_id VARCHAR(32) PRIMARY KEY REFERENCES operation(id), settlement_version BIGINT NOT NULL, recorded_at BIGINT NOT NULL
);
CREATE TABLE book_scope (
 wallet VARCHAR(32) PRIMARY KEY REFERENCES operation(id), start_day DATE NOT NULL,
 opening NUMERIC(36,0) NOT NULL CHECK(opening>=0), start_version BIGINT NOT NULL CHECK(start_version>=0)
);
CREATE TABLE book_close (
 wallet VARCHAR(32) REFERENCES book_scope, business_day DATE NOT NULL,
 closing NUMERIC(36,0) NOT NULL CHECK(closing>=0), credits NUMERIC(48,0) NOT NULL CHECK(credits>=0),
 provider_version BIGINT NOT NULL, evidence_digest VARCHAR(64) NOT NULL,
 PRIMARY KEY(wallet,business_day)
);
CREATE TABLE provider_close (
 wallet VARCHAR(32) REFERENCES book_scope, business_day DATE NOT NULL,
 units NUMERIC(36,0) NOT NULL CHECK(units>=0), provider_version BIGINT NOT NULL,
 evidence_digest VARCHAR(64) NOT NULL, PRIMARY KEY(wallet,business_day)
);
CREATE TABLE book_debit (
 operation_id VARCHAR(32) PRIMARY KEY REFERENCES operation(id), wallet VARCHAR(32) NOT NULL,
 business_day DATE NOT NULL, digest VARCHAR(64) NOT NULL,
 amount NUMERIC(36,0) NOT NULL CHECK(amount>0), actual_fee NUMERIC(36,0) NOT NULL CHECK(actual_fee>=0),
 FOREIGN KEY(wallet,business_day) REFERENCES book_close(wallet,business_day)
);
CREATE INDEX debit_day ON book_debit(wallet,business_day);
CREATE TABLE book_result (
 wallet VARCHAR(32) REFERENCES operation(id), business_day DATE NOT NULL, reason VARCHAR(32) NOT NULL,
 expected NUMERIC(50,0), actual NUMERIC(36,0), provider_version BIGINT, checked_at BIGINT NOT NULL,
 evidence VARCHAR(64), PRIMARY KEY(wallet,business_day)
);
