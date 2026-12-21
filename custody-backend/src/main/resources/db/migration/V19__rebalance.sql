-- Provisioned by operations under the tenant lock, based on independently verified address ownership.
CREATE TABLE rebalance_route (
 firm VARCHAR(128) NOT NULL, source_wallet VARCHAR(32) NOT NULL, target_wallet VARCHAR(32) NOT NULL,
 target_address VARCHAR(512) NOT NULL, revision BIGINT NOT NULL CHECK(revision>0),
 PRIMARY KEY(firm,source_wallet), CHECK(source_wallet<>target_wallet),
 FOREIGN KEY(firm,source_wallet) REFERENCES operation(firm,id),
 FOREIGN KEY(firm,target_wallet) REFERENCES operation(firm,id)
);
CREATE TABLE rebalance_order (
 firm VARCHAR(128) NOT NULL, operation_id VARCHAR(32) PRIMARY KEY, target_wallet VARCHAR(32) NOT NULL,
 FOREIGN KEY(firm,operation_id) REFERENCES operation(firm,id),
 FOREIGN KEY(firm,target_wallet) REFERENCES operation(firm,id)
);
CREATE INDEX inbound_moves ON rebalance_order(firm,target_wallet);
CREATE VIEW pending_asset_change AS
            select c.firm,c.network,c.wallet_mode,c.asset,c.operation_id from asset_change c join operation o on c.operation_id=o.id
            join asset_control a on a.firm=c.firm and a.network=c.network
              and a.wallet_mode=c.wallet_mode and a.asset=c.asset
            left join asset_resolution r on r.operation_id=o.id
            where (o.state in ('PENDING','READY','UNKNOWN')
                  or (o.state='ACCEPTED' and (r.operation_id is null or r.resulting_revision<=c.revision
                    or a.revision<r.resulting_revision or (not exists (
                        select 1 from asset_change later join asset_resolution done on done.operation_id=later.operation_id
                        where later.firm=c.firm and later.network=c.network and later.wallet_mode=c.wallet_mode
                          and later.asset=c.asset and done.resulting_revision>r.resulting_revision)
                    and a.enabled<>case when c.action='ADD' then r.applied else not r.applied end))));
