-- Each platform has a distinct tenant. Legacy rows belong to the cold path.
ALTER TABLE operation ADD COLUMN wallet_mode VARCHAR(4) NOT NULL DEFAULT 'cold'
    CHECK (wallet_mode IN ('cold','hot'));
ALTER TABLE vault_domain ADD COLUMN wallet_mode VARCHAR(4) NOT NULL DEFAULT 'cold'
    CHECK (wallet_mode IN ('cold','hot'));
CREATE INDEX op_mode_window ON operation(firm,network,wallet_mode,kind,created);
CREATE TABLE hot_policy (
    firm VARCHAR(128) NOT NULL, network VARCHAR(32) NOT NULL,
    alias VARCHAR(96) NOT NULL, single_limit NUMERIC(36,0) NOT NULL CHECK(single_limit>0),
    day_limit NUMERIC(36,0) NOT NULL CHECK(day_limit>=single_limit),
    per_minute INT NOT NULL CHECK(per_minute>0), revision BIGINT NOT NULL CHECK(revision>0),
    PRIMARY KEY(firm,network), FOREIGN KEY(firm,network) REFERENCES policy(firm,network)
);
CREATE TABLE platform_topic (
    firm VARCHAR(128) PRIMARY KEY REFERENCES tenant(firm),
    topic VARCHAR(249) NOT NULL UNIQUE, UNIQUE(firm,topic)
);
ALTER TABLE bridge_outbox ADD COLUMN route_firm VARCHAR(128);
ALTER TABLE bridge_outbox ADD CONSTRAINT route_owner FOREIGN KEY(domain_id,route_firm)
    REFERENCES vault_domain(domain_id,firm);
ALTER TABLE bridge_outbox ADD CONSTRAINT route_topic FOREIGN KEY(route_firm,topic)
    REFERENCES platform_topic(firm,topic);
