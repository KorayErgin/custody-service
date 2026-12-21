-- Apply once as schema owner on a dedicated database. Use a separate, non-owner login.
-- psql -v runtime_role=custody_runtime -f ops/runtime-grants.sql
BEGIN;
GRANT SELECT,INSERT ON policy_dispatch,policy_receipt_hold,policy_receipt,ops_receipt,ops_case_event,ops_stop,ops_change,ops_vote,ops_control TO :"runtime_role";
GRANT SELECT ON rebalance_credit,custody_close_required,custody_close,chain_observation,system_observation,active_control,active_stop TO :"runtime_role";
GRANT UPDATE(state) ON ops_change TO :"runtime_role";
GRANT USAGE ON SEQUENCE ops_case_event_seq_seq TO :"runtime_role";
GRANT USAGE ON SCHEMA public TO :"runtime_role";
GRANT SELECT ON tenant,pending_asset_change,rebalance_route,node_snapshot,asset_resolution,asset_control,policy,hot_policy,platform_topic,platform_identity,token_revocation TO :"runtime_role";
GRANT UPDATE (frozen) ON tenant TO :"runtime_role";
GRANT SELECT, INSERT ON operation,rebalance_order,asset_change,intent_receipt,approval,replay,audit_event,audit_receipt TO :"runtime_role";
GRANT UPDATE (state,dispatched,baseline,required_version,balance_version,balance_observed,units,retry_at)
    ON operation TO :"runtime_role";
-- SELECT FOR UPDATE needs UPDATE on at least one column.
GRANT SELECT, UPDATE(id) ON bridge_gate,audit_gate TO :"runtime_role";
GRANT SELECT,INSERT ON bridge_inbox,bridge_effect,bridge_outbox,bridge_projection TO :"runtime_role";
GRANT INSERT ON bridge_quarantine TO :"runtime_role";
GRANT UPDATE(attempts,due_ms,sent_ms) ON bridge_outbox TO :"runtime_role";
GRANT UPDATE(last_seq,event_id) ON bridge_projection TO :"runtime_role";
GRANT SELECT ON vault_domain TO :"runtime_role";
GRANT SELECT, INSERT ON vault_reference TO :"runtime_role";
GRANT SELECT,INSERT ON unfreeze_request,unfreeze_vote,final_rejection TO :"runtime_role";
GRANT UPDATE(state) ON unfreeze_request TO :"runtime_role";
GRANT SELECT,INSERT,UPDATE(acked_at,logged_at) ON ops_alert TO :"runtime_role";
GRANT SELECT,UPDATE(id) ON ops_alert_gate TO :"runtime_role";
GRANT SELECT(id,received_ms) ON bridge_quarantine TO :"runtime_role";
GRANT SELECT ON risk_profile,book_scope,book_close,provider_close,book_debit TO :"runtime_role";
GRANT SELECT,INSERT ON settlement_record,book_result TO :"runtime_role";
GRANT UPDATE(reason,expected,actual,provider_version,checked_at,evidence) ON book_result TO :"runtime_role";
GRANT SELECT,INSERT,UPDATE(attempts,retry_at,lease,delivered_at,last_error) ON siem_delivery TO :"runtime_role";
GRANT SELECT ON retention_proof,retention_signature TO :"runtime_role";
COMMIT;
