alter table notification_events
    add column recipient_reference uuid,
    add constraint fk_notification_recipient_scope
        foreign key (merchant_id, recipient_reference)
        references tenant_notification_recipient_bindings (merchant_id, recipient_reference),
    add constraint ck_notification_recipient_scope
        check (
            recipient_reference is null
            or (ownership_mode = 'TENANT' and source_settlement_id is not null
                and event_type is not null and event_type = 'SETTLEMENT_REQUESTED')
        );
