create table inventory_manual_adjustments (
    id bigserial primary key,
    merchant_id bigint not null,
    store_id bigint not null,
    sku_id bigint not null,
    reference varchar(64) not null,
    actor_id text not null,
    kind varchar(8) not null check (kind in ('IN','OUT','COUNT')),
    quantity bigint not null check (quantity >= 0),
    previous bigint not null check (previous >= 0),
    resulting bigint not null check (resulting >= 0),
    created_at timestamptz not null default clock_timestamp(),
    foreign key (merchant_id, store_id, sku_id)
        references inventory_stock_balances (merchant_id, store_id, sku_id),
    unique (merchant_id, store_id, sku_id, reference)
);
create index inventory_manual_history on inventory_manual_adjustments
    (merchant_id, store_id, sku_id, id desc);
