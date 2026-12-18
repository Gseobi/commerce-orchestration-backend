create table tenant_recovery_policies (
    merchant_id bigint not null references merchants(id),
    version bigint not null check (version > 0),
    max_retries integer not null check (max_retries >= 0),
    created_by text not null check (btrim(created_by) <> ''),
    created_at timestamptz not null default statement_timestamp(),
    primary key (merchant_id, version)
);

alter table orders add column recovery_policy_version bigint,
    add constraint fk_order_recovery_version foreign key (merchant_id, recovery_policy_version)
        references tenant_recovery_policies(merchant_id, version),
    add constraint ck_order_policy_owner check (recovery_policy_version is null or ownership_mode = 'TENANT');

create table tenant_recovery_decisions (
    id bigint generated always as identity primary key,
    merchant_id bigint not null,
    order_id bigint not null,
    policy_version bigint,
    failure text not null,
    retries_used integer not null check (retries_used >= 0),
    replay_safe boolean not null,
    action text not null,
    reason text not null,
    actor_id text not null,
    decided_at timestamptz not null default statement_timestamp(),
    foreign key (merchant_id, order_id) references orders(merchant_id, id),
    foreign key (merchant_id, policy_version) references tenant_recovery_policies(merchant_id, version)
);
create index ix_recovery_order on tenant_recovery_decisions(merchant_id, order_id, id);

create function reject_recovery_mutation() returns trigger language plpgsql as $$
begin
    raise exception 'Recovery history is immutable' using errcode = '23514';
end;
$$;
create trigger freeze_recovery_version before update on orders for each row
    when (old.recovery_policy_version is distinct from new.recovery_policy_version)
    execute function reject_recovery_mutation();
create trigger freeze_recovery_policies before update or delete on tenant_recovery_policies
    for each row execute function reject_recovery_mutation();
create trigger freeze_recovery_decisions before update or delete on tenant_recovery_decisions
    for each row execute function reject_recovery_mutation();
