create table tenant_notification_recipient_bindings (
    merchant_id bigint not null references merchants (id),
    recipient_reference uuid not null,
    bound_at timestamptz not null default current_timestamp,
    revoked_at timestamptz,
    primary key (merchant_id, recipient_reference)
);

create unique index uk_tenant_notification_active_recipient
    on tenant_notification_recipient_bindings (merchant_id)
    where revoked_at is null;
