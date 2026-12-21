CREATE TABLE policy_dispatch (
    operation_id varchar(32) PRIMARY KEY REFERENCES operation(id),
    domain_id varchar(36) NOT NULL REFERENCES vault_domain(domain_id),
    request_id varchar(36) UNIQUE NOT NULL,
    command_digest varchar(64) NOT NULL,
    CHECK (replace(request_id,'-','')=operation_id)
);
CREATE TABLE policy_receipt_hold (
    operation_id varchar(32) PRIMARY KEY REFERENCES policy_dispatch(operation_id)
);
