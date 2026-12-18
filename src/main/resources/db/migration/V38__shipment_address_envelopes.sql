-- No plaintext, key material or recipient identifiers in this table.
create table tenant_shipment_addresses (
    merchant_id bigint not null,
    order_id bigint not null,
    shipment_id bigint not null,
    address_version bigint not null check (address_version > 0),
    key_ref uuid not null unique,
    nonce bytea not null check (octet_length(nonce) = 12),
    ciphertext bytea not null check (octet_length(ciphertext) between 17 and 4112),
    created_at timestamptz not null default statement_timestamp(),
    primary key (merchant_id, shipment_id, address_version),
    foreign key (merchant_id, order_id, shipment_id)
        references tenant_shipments (merchant_id, order_id, id)
);

create function guard_shipment_address() returns trigger language plpgsql as $$
begin
    if tg_op = 'INSERT' then
        perform 1 from tenant_shipments
            where merchant_id = new.merchant_id and order_id = new.order_id
              and id = new.shipment_id and status = 'PREPARED' for update;
        if found then
            return new;
        end if;
    end if;
    raise exception 'Shipment address snapshot rejected' using errcode = '23514';
end;
$$;

create trigger guard_shipment_address_history before insert or update on tenant_shipment_addresses
    for each row execute function guard_shipment_address();
