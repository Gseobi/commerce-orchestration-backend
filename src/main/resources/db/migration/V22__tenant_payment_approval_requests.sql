alter table payments add constraint uk_payments_tenant_binding_scope unique (merchant_id, order_id, id);

alter table merchant_provider_credential_references
    add constraint uk_merchant_provider_reference_scope
    unique (merchant_id, provider_code, environment, reference);

create table tenant_payment_approval_requests (
    payment_id bigint primary key,
    merchant_id bigint not null,
    order_id bigint not null,
    request_id uuid not null unique,
    provider_code varchar(40) not null,
    environment varchar(20) not null,
    credential_reference uuid not null,
    amount numeric(18, 2) not null check (amount > 0),
    currency varchar(10) not null,
    created_at timestamp not null default statement_timestamp(),
    constraint fk_tenant_payment_approval_request_payment
        foreign key (merchant_id, order_id, payment_id) references payments (merchant_id, order_id, id),
    constraint fk_tenant_payment_approval_request_credential
        foreign key (merchant_id, provider_code, environment, credential_reference)
        references merchant_provider_credential_references (merchant_id, provider_code, environment, reference)
);

create function prevent_tenant_payment_approval_request_update() returns trigger
language plpgsql as $function$
begin
    raise exception 'Tenant payment approval request is immutable' using errcode = '23514';
end;
$function$;

create trigger trg_tenant_payment_approval_requests_immutable
    before update on tenant_payment_approval_requests
    for each row execute function prevent_tenant_payment_approval_request_update();
