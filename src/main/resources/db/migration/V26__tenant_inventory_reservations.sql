alter table orders add constraint uk_orders_inventory_scope unique (merchant_id, id, store_id);
alter table tenant_order_lines add constraint uk_tenant_order_lines_reservation_scope
    unique (merchant_id, order_id, sku_id, quantity);

create table inventory_reservation_batches (
    merchant_id bigint not null,
    order_id bigint not null,
    store_id bigint not null,
    status varchar(12) not null default 'RESERVED',
    constraint pk_inventory_reservation_batches primary key (merchant_id, order_id),
    constraint uk_inventory_reservation_batches_scope unique (merchant_id, order_id, store_id),
    constraint fk_inventory_reservation_batches_order foreign key (merchant_id, order_id, store_id)
        references orders (merchant_id, id, store_id),
    constraint ck_inventory_reservation_batches_status check (status in ('RESERVED', 'RELEASED', 'COMMITTED'))
);

create table inventory_reservation_items (
    merchant_id bigint not null,
    order_id bigint not null,
    store_id bigint not null,
    sku_id bigint not null,
    quantity integer not null,
    constraint pk_inventory_reservation_items primary key (merchant_id, order_id, sku_id),
    constraint uk_inventory_reservation_items_quantity unique (merchant_id, order_id, sku_id, quantity),
    constraint fk_inventory_reservation_items_batch foreign key (merchant_id, order_id, store_id)
        references inventory_reservation_batches (merchant_id, order_id, store_id),
    constraint fk_inventory_reservation_items_line foreign key (merchant_id, order_id, sku_id, quantity)
        references tenant_order_lines (merchant_id, order_id, sku_id, quantity),
    constraint fk_inventory_reservation_items_balance foreign key (merchant_id, store_id, sku_id)
        references inventory_stock_balances (merchant_id, store_id, sku_id)
);

create table inventory_stock_movements (
    id bigint generated always as identity primary key,
    merchant_id bigint not null,
    order_id bigint not null,
    sku_id bigint not null,
    quantity integer not null,
    movement_kind varchar(12) not null,
    created_at timestamptz not null default statement_timestamp(),
    constraint uk_inventory_stock_movements_transition unique (merchant_id, order_id, sku_id, movement_kind),
    constraint fk_inventory_stock_movements_reservation foreign key (merchant_id, order_id, sku_id, quantity)
        references inventory_reservation_items (merchant_id, order_id, sku_id, quantity),
    constraint ck_inventory_stock_movements_kind check (movement_kind in ('RESERVED', 'RELEASED', 'COMMITTED'))
);

create unique index uk_inventory_stock_movements_terminal
    on inventory_stock_movements (merchant_id, order_id, sku_id)
    where movement_kind in ('RELEASED', 'COMMITTED');

create function prevent_inventory_movement_mutation() returns trigger
language plpgsql as $function$
begin
    raise exception 'Stock movement journal is append-only' using errcode = '23514';
end;
$function$;

create trigger trg_inventory_stock_movements_append_only
    before update or delete on inventory_stock_movements for each row execute function prevent_inventory_movement_mutation();
