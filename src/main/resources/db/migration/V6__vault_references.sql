-- Domain ownership is provisioned by the operator, never learned from an event.
CREATE TABLE vault_domain (
    domain_id VARCHAR(36) PRIMARY KEY,
    firm VARCHAR(128) NOT NULL REFERENCES tenant(firm),
    UNIQUE(domain_id,firm)
);
ALTER TABLE operation ADD CONSTRAINT operation_firm_id UNIQUE(firm,id);
CREATE TABLE vault_reference (
    domain_id VARCHAR(36) NOT NULL,
    entity_kind VARCHAR(16) NOT NULL CHECK(entity_kind IN ('ACCOUNT','INTENT','TRANSFER','TRANSACTION')),
    entity_id VARCHAR(36) NOT NULL,
    firm VARCHAR(128) NOT NULL,
    operation_id VARCHAR(32) NOT NULL,
    PRIMARY KEY(domain_id,entity_kind,entity_id,operation_id),
    FOREIGN KEY(domain_id,firm) REFERENCES vault_domain(domain_id,firm),
    FOREIGN KEY(firm,operation_id) REFERENCES operation(firm,id)
);
CREATE INDEX vault_reference_operation ON vault_reference(firm,operation_id);
