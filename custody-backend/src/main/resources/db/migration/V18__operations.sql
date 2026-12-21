ALTER TABLE operation ADD COLUMN balance_observed BIGINT;
CREATE TABLE node_snapshot (
    firm VARCHAR(128) REFERENCES tenant(firm), network VARCHAR(32) NOT NULL,
    height BIGINT NOT NULL, tip BIGINT NOT NULL, syncing BOOLEAN NOT NULL,
    observed_at BIGINT NOT NULL, max_lag BIGINT NOT NULL CHECK(max_lag>=0),
    max_age INT NOT NULL CHECK(max_age BETWEEN 1 AND 300),
    PRIMARY KEY(firm,network)
);
-- Controlled externally, never written by the proxy. clearance_at attests zero exposure.
CREATE TABLE asset_control (
    firm VARCHAR(128) NOT NULL, network VARCHAR(32) NOT NULL,
    wallet_mode VARCHAR(4) NOT NULL CHECK(wallet_mode IN ('cold','hot')),
    asset VARCHAR(32) NOT NULL, domain_id VARCHAR(36) NOT NULL,
    revision BIGINT NOT NULL CHECK(revision>0), enabled BOOLEAN NOT NULL,
    clearance_at BIGINT,
    PRIMARY KEY(firm,network,wallet_mode,asset),
    FOREIGN KEY(domain_id,firm) REFERENCES vault_domain(domain_id,firm)
);
CREATE TABLE asset_change (
    operation_id VARCHAR(32) PRIMARY KEY, firm VARCHAR(128) NOT NULL,
    network VARCHAR(32) NOT NULL, wallet_mode VARCHAR(4) NOT NULL, asset VARCHAR(32) NOT NULL,
    domain_id VARCHAR(36) NOT NULL, revision BIGINT NOT NULL, action VARCHAR(6) NOT NULL CHECK(action IN ('ADD','REMOVE')),
    FOREIGN KEY(domain_id,firm) REFERENCES vault_domain(domain_id,firm),
    FOREIGN KEY(firm,operation_id) REFERENCES operation(firm,id),
    FOREIGN KEY(firm,network,wallet_mode,asset) REFERENCES asset_control(firm,network,wallet_mode,asset)
);
CREATE INDEX asset_scope ON asset_change(firm,network,wallet_mode,asset,revision);
CREATE TABLE intent_receipt (
    operation_id VARCHAR(32) PRIMARY KEY REFERENCES asset_change(operation_id),
    request_id VARCHAR(36) NOT NULL UNIQUE, received_at BIGINT NOT NULL
);
-- Independently verified final outcome, never inferred from HTTP acceptance.
CREATE TABLE asset_resolution (
    operation_id VARCHAR(32) PRIMARY KEY REFERENCES intent_receipt(operation_id),
    resulting_revision BIGINT NOT NULL CHECK(resulting_revision>0),
    applied BOOLEAN NOT NULL, evidence_digest CHAR(64) NOT NULL
);
