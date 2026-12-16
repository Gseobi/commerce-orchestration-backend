alter table tenant_shipments
    drop constraint tenant_shipments_status_check,
    add column cancelled_by varchar(120),
    add column cancelled_at timestamptz,
    add column cancellation_id uuid,
    add constraint ck_shipment_state check (
        (status = 'PREPARED' and cancelled_by is null and cancelled_at is null and cancellation_id is null)
        or (status = 'CANCELLED' and cancelled_by is not null and length(btrim(cancelled_by)) > 0
            and cancelled_at is not null and cancellation_id is not null)
    );

create function preserve_cancelled_shipment() returns trigger language plpgsql as $$
begin
    if old.status = 'CANCELLED' then
        raise exception 'Cancelled shipment is terminal' using errcode = '23514';
    end if;
    if tg_op = 'DELETE' then
        return old;
    end if;
    return new;
end;
$$;

create trigger trg_preserve_cancelled_shipment before update or delete on tenant_shipments
    for each row execute function preserve_cancelled_shipment();
