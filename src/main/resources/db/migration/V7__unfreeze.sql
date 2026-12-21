CREATE TABLE unfreeze_request(
 id VARCHAR(32) PRIMARY KEY, firm VARCHAR(128) NOT NULL REFERENCES tenant(firm),
 requester VARCHAR(128) NOT NULL, person VARCHAR(128) NOT NULL, created BIGINT NOT NULL,
 digest CHAR(64) NOT NULL, state VARCHAR(16) NOT NULL
);
CREATE INDEX unfreeze_pending ON unfreeze_request(firm,state);
CREATE TABLE unfreeze_vote(
 request_id VARCHAR(32) REFERENCES unfreeze_request(id), actor VARCHAR(128),
 person VARCHAR(128) NOT NULL, PRIMARY KEY(request_id,actor), UNIQUE(request_id,person)
);
