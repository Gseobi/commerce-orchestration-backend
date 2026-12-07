alter table notification_events add column lease_until timestamp;

create index idx_tenant_settlement_notification_claim
    on notification_events (status, next_attempt_at, id)
    where ownership_mode = 'TENANT' and event_type = 'SETTLEMENT_REQUESTED'
      and source_settlement_id is not null and status in ('READY', 'RETRY_SCHEDULED');

create index idx_tenant_settlement_notification_lease
    on notification_events (lease_until, id)
    where ownership_mode = 'TENANT' and event_type = 'SETTLEMENT_REQUESTED'
      and source_settlement_id is not null and status = 'PROCESSING';
