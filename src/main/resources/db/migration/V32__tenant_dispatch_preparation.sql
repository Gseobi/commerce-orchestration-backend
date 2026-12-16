create table tenant_shipments (
    id bigint generated always as identity primary key,
    merchant_id bigint not null,
    order_id bigint not null,
    store_id bigint not null,
    request_id uuid not null,
    prepared_by varchar(120) not null,
    prepared_at timestamptz not null default statement_timestamp(),
    status varchar(24) not null default 'PREPARED' check (status = 'PREPARED'),
    unique (merchant_id, order_id),
    unique (merchant_id, request_id),
    unique (merchant_id, order_id, id),
    foreign key (merchant_id, order_id, store_id) references orders(merchant_id, id, store_id)
);

create table tenant_parcels (
    id bigint generated always as identity primary key,
    merchant_id bigint not null,
    order_id bigint not null,
    shipment_id bigint not null,
    unique (merchant_id, order_id),
    unique (merchant_id, order_id, id),
    foreign key (merchant_id, order_id, shipment_id) references tenant_shipments(merchant_id, order_id, id)
);

create table tenant_parcel_lines (
    merchant_id bigint not null,
    order_id bigint not null,
    parcel_id bigint not null,
    sku_id bigint not null,
    quantity integer not null check (quantity > 0),
    primary key (merchant_id, order_id, sku_id),
    foreign key (merchant_id, order_id, parcel_id) references tenant_parcels(merchant_id, order_id, id),
    foreign key (merchant_id, order_id, sku_id, quantity)
        references inventory_reservation_items(merchant_id, order_id, sku_id, quantity)
);
