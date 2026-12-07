create table merchant_membership_audit (
    id bigserial primary key,
    merchant_id bigint not null,
    requested_by varchar(120) not null,
    target_actor_id varchar(120) not null,
    target_role varchar(30) not null,
    action varchar(30) not null,
    created_at timestamp with time zone not null default statement_timestamp(),
    constraint fk_membership_audit_scope foreign key (merchant_id, target_actor_id)
        references merchant_memberships (merchant_id, actor_id),
    constraint ck_membership_audit_action check (action in ('OPERATOR_BOOTSTRAPPED', 'MEMBERSHIP_REVOKED')),
    constraint ck_membership_audit_role check (target_role in ('VIEWER', 'OPERATOR'))
);

create index idx_membership_audit_merchant on merchant_membership_audit (merchant_id, created_at, id);
