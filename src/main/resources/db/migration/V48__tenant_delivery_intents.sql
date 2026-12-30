-- Preparation, cancellation, dispatch and completion are irreversible milestones.
alter table tenant_shipments
    drop constraint ck_shipment_state,
    add column dispatched_by varchar(120),
    add column delivered_by varchar(120),
    add constraint ck_shipment_state check (
        (status = 'CANCELLED' and cancelled_by is not null and length(btrim(cancelled_by)) > 0
            and cancelled_at is not null and cancellation_id is not null)
        or (status in ('PREPARED', 'IN_TRANSIT', 'DELIVERED')
            and cancelled_by is null and cancelled_at is null and cancellation_id is null)
    ),
    add constraint ck_shipment_actors check (
        (status in ('IN_TRANSIT', 'DELIVERED')) = (dispatched_by is not null)
        and (status = 'DELIVERED') = (delivered_by is not null)
        and (dispatched_by is null or length(btrim(dispatched_by)) > 0)
        and (delivered_by is null or length(btrim(delivered_by)) > 0)
    );

drop index uq_shipment_active;
create unique index uq_shipment_active on tenant_shipments(merchant_id, order_id)
    where status <> 'CANCELLED';

-- Preserve V34's guards on preparation identity and immutable parcel contents.
create or replace function guard_shipment_preparation() returns trigger language plpgsql as $$
begin
    if tg_op = 'INSERT' then
        if new.status = 'PREPARED' then
            return new;
        end if;
    elsif tg_op = 'UPDATE' and tg_table_name = 'tenant_shipments' then
        if ((old.status = 'PREPARED' and new.status in ('CANCELLED', 'IN_TRANSIT'))
            or (old.status = 'IN_TRANSIT' and new.status = 'DELIVERED'
                and old.dispatched_by = new.dispatched_by))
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

-- No recipient addresses, provider credentials, or claims of actual delivery to a channel.
create table tenant_delivery_intents (
    merchant_id bigint not null,
    order_id bigint not null,
    shipment_id bigint not null,
    milestone varchar(24) not null check (milestone in ('IN_TRANSIT', 'DELIVERED')),
    audience varchar(16) not null check (audience in ('CUSTOMER', 'MERCHANT')),
    created_at timestamptz not null default statement_timestamp(),
    primary key (merchant_id, order_id, shipment_id, milestone, audience),
    foreign key (merchant_id, order_id, shipment_id)
        references tenant_shipments(merchant_id, order_id, id)
);

create function enqueue_delivery_intents() returns trigger language plpgsql as $$
begin
    insert into tenant_delivery_intents(merchant_id, order_id, shipment_id, milestone, audience)
    values (new.merchant_id, new.order_id, new.id, new.status, 'MERCHANT'),
           (new.merchant_id, new.order_id, new.id, new.status, 'CUSTOMER');
    return new;
end;
$$;

create trigger enqueue_delivery_intents after update on tenant_shipments
    for each row when (new.status in ('IN_TRANSIT', 'DELIVERED'))
    execute function enqueue_delivery_intents();
