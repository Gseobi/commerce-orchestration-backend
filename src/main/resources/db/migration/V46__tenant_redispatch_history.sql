-- Make the V32 preflight and constraint replacement atomic with respect to dispatch writers.
lock table tenant_shipments, tenant_parcels, tenant_parcel_lines in access exclusive mode;

-- V32 already excludes duplicate roots, parcels and SKUs, and requires each packed
-- quantity to reference a reservation item. Reject incomplete history before widening keys.
do $$
begin
    if exists (
        select 1
        from tenant_shipments s
        left join tenant_parcels p on (p.merchant_id, p.order_id, p.shipment_id) = (s.merchant_id, s.order_id, s.id)
        left join inventory_reservation_items r on (r.merchant_id, r.order_id) = (s.merchant_id, s.order_id)
        left join tenant_parcel_lines l on (l.merchant_id, l.order_id, l.parcel_id, l.sku_id, l.quantity)
            = (s.merchant_id, s.order_id, p.id, r.sku_id, r.quantity)
        group by s.id
        having count(r.sku_id) = 0 or count(l.sku_id) <> count(r.sku_id)
    ) then
        raise exception 'Incomplete shipment history. Reconcile before redispatch migration' using errcode = '23514';
    end if;
end;
$$;

alter table tenant_shipments
    drop constraint tenant_shipments_merchant_id_order_id_key,
    add column previous_shipment_id bigint,
    add column redispatch_reason varchar(200),
    add column evidence_id uuid,
    add column evidence_valid_until timestamptz,
    add constraint fk_redispatch_previous foreign key (merchant_id, order_id, previous_shipment_id)
        references tenant_shipments(merchant_id, order_id, id),
    add constraint ck_redispatch_history check (
        (previous_shipment_id is null and redispatch_reason is null
            and evidence_id is null and evidence_valid_until is null)
        or (previous_shipment_id is not null and previous_shipment_id < id
            and redispatch_reason is not null and redispatch_reason ~ '[^[:space:]]'
            and evidence_id is not null and evidence_valid_until is not null
            and evidence_valid_until > prepared_at)
    );

create unique index uq_shipment_root on tenant_shipments(merchant_id, order_id)
    where previous_shipment_id is null;
create unique index uq_shipment_active on tenant_shipments(merchant_id, order_id)
    where status = 'PREPARED';
create unique index uq_shipment_successor on tenant_shipments(merchant_id, order_id, previous_shipment_id)
    where previous_shipment_id is not null;
create unique index uq_shipment_evidence on tenant_shipments(evidence_id) where evidence_id is not null;

alter table tenant_parcels
    drop constraint tenant_parcels_merchant_id_order_id_key,
    add constraint uq_parcel_per_shipment unique (merchant_id, order_id, shipment_id);

alter table tenant_parcel_lines
    drop constraint tenant_parcel_lines_pkey,
    add primary key (merchant_id, order_id, parcel_id, sku_id);

-- V33 keeps the predecessor terminal. V34 still protects the original preparation
-- and parcel history. In particular, a later cancellation cannot rewrite this evidence.
create function guard_redispatch_history() returns trigger language plpgsql as $$
begin
    if tg_op = 'UPDATE' then
        if (old.previous_shipment_id, old.redispatch_reason, old.evidence_id, old.evidence_valid_until)
            is distinct from
           (new.previous_shipment_id, new.redispatch_reason, new.evidence_id, new.evidence_valid_until) then
            raise exception 'Redispatch history is immutable' using errcode = '23514';
        end if;
    elsif new.previous_shipment_id is not null then
        if not exists (
            select 1 from tenant_shipments
            where merchant_id = new.merchant_id and order_id = new.order_id
                and id = new.previous_shipment_id and status = 'CANCELLED'
        ) or new.evidence_valid_until <= clock_timestamp() then
            raise exception 'Redispatch requires a cancelled predecessor and current evidence' using errcode = '23514';
        end if;
    end if;
    return new;
end;
$$;

create trigger guard_redispatch_history before insert or update on tenant_shipments
    for each row execute function guard_redispatch_history();
