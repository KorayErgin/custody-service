CREATE TABLE bridge_projection (
 domain_id VARCHAR(36) NOT NULL, action_code VARCHAR(48) NOT NULL,
 entity_key VARCHAR(36) NOT NULL, last_seq BIGINT NOT NULL, event_id VARCHAR(36) NOT NULL,
 review_required BOOLEAN NOT NULL,
 PRIMARY KEY(domain_id,action_code,entity_key)
);
