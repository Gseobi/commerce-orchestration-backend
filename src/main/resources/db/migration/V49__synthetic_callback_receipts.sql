-- A receipt only records a validated synthetic recheck notice, never approval.
create table synthetic_callback_receipts (
    merchant_id bigint not null references merchants(id),
    event_id uuid not null,
    payload_hash bytea not null check (octet_length(payload_hash) = 32),
    issued_at bigint not null,
    primary key (merchant_id, event_id)
);
create index idx_synthetic_callback_window on synthetic_callback_receipts (merchant_id, issued_at);
