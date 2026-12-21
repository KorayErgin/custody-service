-- Only the independently operated retention verifier may issue these proofs.
CREATE TABLE retention_proof (
 seq BIGINT PRIMARY KEY REFERENCES audit_receipt(seq),
 digest CHAR(64) NOT NULL, object_id VARCHAR(128) NOT NULL UNIQUE,
 verified_at BIGINT NOT NULL, retained_until BIGINT NOT NULL,
 CHECK(retained_until>verified_at), CHECK(length(trim(object_id))>0)
);
CREATE INDEX audit_receipt_age ON audit_receipt(archived,seq);
CREATE INDEX op_activity ON operation(firm,network,maker,created);
CREATE INDEX op_dispatch ON operation(firm,network,dispatched);
CREATE INDEX op_history ON operation(wallet,state,dispatched,id);
CREATE INDEX book_last_match ON book_result(wallet,reason,business_day);
