-- Claim before sending. A missing response never authorizes another confirmation.
create table tenant_toss_confirmation_claims (
    request_id uuid primary key references tenant_payment_approval_requests(request_id),
    claimed_at timestamptz not null default statement_timestamp()
);
