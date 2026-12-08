create table catalog_products (
    id bigserial primary key,
    merchant_id bigint not null references merchants(id),
    name varchar(120) not null,
    constraint uk_catalog_products_merchant_id unique (merchant_id, id),
    constraint ck_catalog_products_name check (length(btrim(name)) > 0)
);

create table catalog_skus (
    id bigserial primary key,
    merchant_id bigint not null,
    product_id bigint not null,
    sku_code varchar(64) not null,
    unit_price numeric(18, 2) not null,
    currency varchar(3) not null,
    sellable boolean not null default true,
    constraint uk_catalog_skus_merchant_id unique (merchant_id, id),
    constraint uk_catalog_skus_merchant_code unique (merchant_id, sku_code),
    constraint fk_catalog_skus_merchant_product foreign key (merchant_id, product_id)
        references catalog_products (merchant_id, id),
    constraint ck_catalog_skus_code check (sku_code ~ '^[A-Z0-9-]{1,64}$'),
    constraint ck_catalog_skus_price check (unit_price > 0 and unit_price <> 'NaN'::numeric),
    constraint ck_catalog_skus_currency check (currency ~ '^[A-Z]{3}$')
);

create index idx_catalog_skus_merchant_product on catalog_skus (merchant_id, product_id);
