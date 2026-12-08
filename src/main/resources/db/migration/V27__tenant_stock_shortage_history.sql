create table inventory_shortage_thresholds (
    merchant_id bigint not null,
    store_id bigint not null,
    sku_id bigint not null,
    threshold bigint not null check (threshold >= 0),
    primary key (merchant_id, store_id, sku_id),
    constraint fk_inventory_shortage_threshold_balance foreign key (merchant_id, store_id, sku_id)
        references inventory_stock_balances (merchant_id, store_id, sku_id)
);

alter table inventory_stock_movements
    add constraint uk_inventory_stock_movements_shortage_scope unique (merchant_id, order_id, sku_id, id);

create table inventory_shortage_events (
    movement_id bigint primary key,
    merchant_id bigint not null,
    order_id bigint not null,
    store_id bigint not null,
    sku_id bigint not null,
    threshold bigint not null,
    available_before bigint not null,
    available_after bigint not null,
    created_at timestamptz not null default statement_timestamp(),
    constraint fk_inventory_shortage_event_movement foreign key (merchant_id, order_id, sku_id, movement_id)
        references inventory_stock_movements (merchant_id, order_id, sku_id, id),
    constraint fk_inventory_shortage_event_batch foreign key (merchant_id, order_id, store_id)
        references inventory_reservation_batches (merchant_id, order_id, store_id),
    constraint fk_inventory_shortage_event_balance foreign key (merchant_id, store_id, sku_id)
        references inventory_stock_balances (merchant_id, store_id, sku_id),
    constraint ck_inventory_shortage_crossing check (
        threshold >= 0 and available_after >= 0
        and available_before > threshold and available_after <= threshold
    )
);

create index idx_inventory_shortage_event_scope
    on inventory_shortage_events (merchant_id, store_id, sku_id, movement_id);

create function prevent_inventory_shortage_mutation() returns trigger
language plpgsql as $function$
begin
    raise exception 'Stock shortage history is append-only' using errcode = '23514';
end;
$function$;

create trigger trg_inventory_shortage_events_append_only
    before update or delete on inventory_shortage_events
    for each row execute function prevent_inventory_shortage_mutation();
