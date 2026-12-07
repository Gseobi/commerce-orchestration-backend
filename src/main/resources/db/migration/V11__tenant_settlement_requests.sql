alter table settlements
    add column source_outbox_id bigint,
    add constraint uk_settlements_source_outbox unique (source_outbox_id);

create unique index uk_tenant_settlement_outbox
    on outbox_events (merchant_id, order_id)
    where ownership_mode = 'TENANT' and event_type = 'TENANT_SETTLEMENT_REQUESTED';
