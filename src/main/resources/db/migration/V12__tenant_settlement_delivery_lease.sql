alter table outbox_events add column lease_until timestamp;

create index idx_tenant_settlement_lease
    on outbox_events (lease_until, id)
    where ownership_mode = 'TENANT' and status = 'PROCESSING';
