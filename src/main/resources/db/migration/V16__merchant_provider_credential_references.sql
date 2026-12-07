create table merchant_provider_credential_references (
    reference uuid primary key,
    merchant_id bigint not null references merchants (id),
    provider_code varchar(40) not null,
    environment varchar(20) not null,
    status varchar(20) not null default 'PENDING',
    created_at timestamp with time zone not null default current_timestamp,
    updated_at timestamp with time zone not null default current_timestamp,
    constraint uk_merchant_provider_credential_scope unique (merchant_id, provider_code, environment),
    constraint ck_merchant_provider_credential_code check (provider_code ~ '^[a-z][a-z0-9-]{0,39}$'),
    constraint ck_merchant_provider_credential_env check (environment in ('SANDBOX', 'PRODUCTION')),
    constraint ck_merchant_provider_credential_status check (status in ('PENDING', 'ACTIVE', 'DISABLED'))
);
