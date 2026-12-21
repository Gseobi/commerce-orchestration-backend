create index ix_consumer_failure_queue
    on tenant_consumer_failures (recorded_at, topic, partition_id, record_offset);

create table tenant_consumer_failure_reviews (
    topic varchar(249) not null,
    partition_id integer not null,
    record_offset bigint not null,
    outcome text not null check (outcome in ('ALREADY_APPLIED', 'RECOVERED')),
    evidence_ref uuid not null,
    reviewed_by name not null,
    reviewed_at timestamptz not null,
    primary key (topic, partition_id, record_offset),
    foreign key (topic, partition_id, record_offset)
        references tenant_consumer_failures (topic, partition_id, record_offset)
);

create function stamp_consumer_failure_review() returns trigger language plpgsql as $$
begin
    if tg_op <> 'INSERT' then
        raise exception 'Consumer failure reviews are immutable' using errcode = '23514';
    end if;
    new.reviewed_by := session_user;
    new.reviewed_at := statement_timestamp();
    return new;
end;
$$;

create trigger protect_consumer_failure_reviews
    before insert or update or delete on tenant_consumer_failure_reviews
    for each row execute function stamp_consumer_failure_review();

create view pending_consumer_failures as
select f.topic, f.partition_id, f.record_offset, f.failure_type, f.recorded_at
from tenant_consumer_failures f
where not exists (
    select 1 from tenant_consumer_failure_reviews r
    where (r.topic, r.partition_id, r.record_offset) = (f.topic, f.partition_id, f.record_offset)
);
