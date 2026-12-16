-- V33 already protects terminal rows. Preserve the original allocation and
-- preparation identity throughout the only supported transition.
create function guard_shipment_preparation() returns trigger language plpgsql as $$
begin
    if tg_op = 'INSERT' then
        if new.status = 'PREPARED' then
            return new;
        end if;
    elsif tg_op = 'UPDATE' and tg_table_name = 'tenant_shipments' then
        if old.status = 'PREPARED' and new.status = 'CANCELLED'
           and (old.id, old.merchant_id, old.order_id, old.store_id,
                old.request_id, old.prepared_by, old.prepared_at)
             is not distinct from
               (new.id, new.merchant_id, new.order_id, new.store_id,
                new.request_id, new.prepared_by, new.prepared_at) then
            return new;
        end if;
    end if;
    raise exception 'Invalid change to shipment preparation history' using errcode = '23514';
end;
$$;

create trigger guard_shipment_history before insert or update or delete on tenant_shipments
    for each row execute function guard_shipment_preparation();
create trigger guard_parcel_history before update or delete on tenant_parcels
    for each row execute function guard_shipment_preparation();
create trigger guard_parcel_line_history before update or delete on tenant_parcel_lines
    for each row execute function guard_shipment_preparation();
