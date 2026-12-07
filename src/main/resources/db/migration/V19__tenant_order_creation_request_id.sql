alter table orders
    add column creation_request_id uuid,
    add constraint ck_orders_tenant_creation_request
        check (creation_request_id is null or ownership_mode = 'TENANT');

create unique index uk_orders_tenant_creation_request
    on orders (merchant_id, creation_request_id)
    where ownership_mode = 'TENANT' and creation_request_id is not null;

create function prevent_order_creation_request_change() returns trigger
language plpgsql as $function$
begin
    if new.creation_request_id is distinct from old.creation_request_id
        or (old.creation_request_id is not null
            and row(new.customer_id, new.total_amount, new.currency)
                is distinct from row(old.customer_id, old.total_amount, old.currency)) then
        raise exception 'Order creation request identity is immutable' using errcode = '23514';
    end if;
    return new;
end;
$function$;

create trigger trg_orders_immutable_creation_request
    before update on orders for each row execute function prevent_order_creation_request_change();
