alter table catalog_skus add column options jsonb not null default '{}'::jsonb,
    add constraint ck_catalog_sku_options check (jsonb_typeof(options) = 'object');

-- Existing SKUs without a selection can coexist on the same product.
create unique index uk_catalog_sku_options on catalog_skus (merchant_id, product_id, options)
    where options <> '{}'::jsonb;

create function preserve_sku_options() returns trigger language plpgsql as $$
begin
    if new.options is distinct from old.options then
        raise exception 'SKU options are immutable' using errcode = '23514';
    end if;
    return new;
end;
$$;
create trigger trg_preserve_sku_options before update of options on catalog_skus
    for each row execute function preserve_sku_options();
