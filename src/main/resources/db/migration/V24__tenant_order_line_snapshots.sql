create table tenant_order_lines (
    merchant_id bigint not null,
    order_id bigint not null,
    sku_id bigint not null,
    sku_code varchar(64) not null,
    product_name varchar(120) not null,
    quantity integer not null,
    unit_price numeric(18, 2) not null,
    currency varchar(3) not null,
    constraint pk_tenant_order_lines primary key (merchant_id, order_id, sku_id),
    constraint fk_tenant_order_lines_owner_order foreign key (merchant_id, order_id)
        references orders (merchant_id, id),
    constraint fk_tenant_order_lines_owner_sku foreign key (merchant_id, sku_id)
        references catalog_skus (merchant_id, id),
    constraint ck_tenant_order_lines_quantity check (quantity > 0),
    constraint ck_tenant_order_lines_price check (unit_price > 0 and unit_price <> 'NaN'::numeric),
    constraint ck_tenant_order_lines_currency check (currency ~ '^[A-Z]{3}$')
);

create index idx_tenant_order_lines_owner_sku on tenant_order_lines (merchant_id, sku_id);

create function prevent_tenant_order_line_mutation() returns trigger
language plpgsql as $function$
begin
    raise exception 'Order line snapshot is immutable' using errcode = '23514';
end;
$function$;

create trigger trg_tenant_order_lines_immutable
    before update or delete on tenant_order_lines for each row execute function prevent_tenant_order_line_mutation();
