create table tenant_shipment_address_audit (
    id bigint generated always as identity primary key,
    merchant_id bigint not null,
    order_id bigint not null,
    shipment_id bigint not null,
    address_version bigint not null check (address_version > 0),
    actor_id varchar(120) not null,
    action varchar(24) not null check (action in ('STORED', 'OPEN_REQUESTED')),
    recorded_at timestamptz not null default statement_timestamp(),
    foreign key (merchant_id, order_id, shipment_id)
        references tenant_shipments (merchant_id, order_id, id)
);
create index ix_address_audit_shipment
    on tenant_shipment_address_audit (merchant_id, shipment_id, id);

create function protect_address_audit() returns trigger language plpgsql as $$
begin
    raise exception 'Shipment address audit is append-only' using errcode = '23514';
end;
$$;

create trigger keep_address_audit before update or delete on tenant_shipment_address_audit
    for each row execute function protect_address_audit();
