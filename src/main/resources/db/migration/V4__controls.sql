CREATE TABLE audit_receipt (
  seq BIGINT PRIMARY KEY REFERENCES audit_event(seq),
  digest CHAR(64) NOT NULL,
  archived BIGINT NOT NULL
);
CREATE TABLE audit_gate (id INT PRIMARY KEY);
INSERT INTO audit_gate VALUES(1);
CREATE INDEX audit_operation ON audit_event(firm,ref,seq);

-- Provisioned by an independent identity administration role.
CREATE TABLE platform_identity (
  firm VARCHAR(128) REFERENCES tenant(firm), actor VARCHAR(128) NOT NULL,
  person VARCHAR(128) NOT NULL, role_name VARCHAR(16) NOT NULL,
  active_until BIGINT NOT NULL,
  PRIMARY KEY(firm,actor),
  CHECK(role_name IN ('maker','checker','reader','risk'))
);
CREATE TABLE token_revocation (
  firm VARCHAR(128) REFERENCES tenant(firm), token_id VARCHAR(128) NOT NULL,
  PRIMARY KEY(firm,token_id)
);
