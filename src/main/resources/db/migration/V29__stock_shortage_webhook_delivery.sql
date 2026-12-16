alter table stock_shortage_notification_inbox
    add column status varchar(24) not null default 'READY',
    add column destination_hash char(64),
    add column attempts integer not null default 0,
    add column next_attempt_at timestamptz default current_timestamp,
    add column lease_until timestamptz,
    add column failure_code varchar(48),
    add column accepted_at timestamptz,
    add constraint ck_stock_webhook_status check (status in ('READY','PROCESSING','RETRY','ACCEPTED','REVIEW')),
    add constraint ck_stock_webhook_attempts check (attempts between 0 and 3);

create index idx_stock_webhook_due on stock_shortage_notification_inbox (next_attempt_at, movement_id)
    where status in ('READY','RETRY');
