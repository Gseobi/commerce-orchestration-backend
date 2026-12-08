create table inventory_stock_balances (
    merchant_id bigint not null,
    store_id bigint not null,
    sku_id bigint not null,
    on_hand bigint not null,
    reserved bigint not null default 0,
    constraint pk_inventory_stock_balances primary key (merchant_id, store_id, sku_id),
    constraint fk_inventory_stock_balances_store foreign key (merchant_id, store_id)
        references stores (merchant_id, id),
    constraint fk_inventory_stock_balances_sku foreign key (merchant_id, sku_id)
        references catalog_skus (merchant_id, id),
    constraint ck_inventory_stock_balances_quantities check (on_hand >= reserved and reserved >= 0)
);
