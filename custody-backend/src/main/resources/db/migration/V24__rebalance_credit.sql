CREATE TABLE rebalance_credit (
 operation_id VARCHAR(32) PRIMARY KEY REFERENCES operation(id),
 target_wallet VARCHAR(32) NOT NULL REFERENCES operation(id),
 business_day DATE NOT NULL, amount NUMERIC(36,0) NOT NULL CHECK(amount>0),
 digest VARCHAR(64) NOT NULL, evidence_digest VARCHAR(64) NOT NULL UNIQUE
);
CREATE INDEX incoming_credit ON rebalance_credit(target_wallet,business_day);
