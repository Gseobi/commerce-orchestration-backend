alter table settlements
    add constraint uk_settlements_owner_order_id unique (merchant_id, order_id, id);

alter table notification_events
    add column source_settlement_id bigint,
    add column event_type varchar(100),
    add column template_key varchar(100),
    add constraint fk_notification_source_settlement
        foreign key (merchant_id, order_id, source_settlement_id)
        references settlements (merchant_id, order_id, id),
    add constraint ck_notification_source_settlement
        check (
            (source_settlement_id is null and event_type is null and template_key is null)
            or (ownership_mode = 'TENANT' and source_settlement_id is not null
                and event_type is not null and template_key is not null)
        );

create unique index uk_tenant_settlement_notification
    on notification_events (merchant_id, source_settlement_id, event_type)
    where ownership_mode = 'TENANT' and source_settlement_id is not null;
