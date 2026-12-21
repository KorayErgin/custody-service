ALTER TABLE ops_receipt ADD COLUMN owner_hash VARCHAR(64);
-- Block the upgrade on ambiguous historical bindings. Resolve against Vault before retrying.
UPDATE policy_receipt SET request_id=lower(request_id) WHERE request_id<>lower(request_id);
ALTER TABLE policy_receipt ADD CONSTRAINT canonical_request CHECK (request_id=lower(request_id));
CREATE UNIQUE INDEX policy_request_once ON policy_receipt(request_id);
ALTER TABLE policy_receipt ADD COLUMN domain_id VARCHAR(36) REFERENCES vault_domain(domain_id);
