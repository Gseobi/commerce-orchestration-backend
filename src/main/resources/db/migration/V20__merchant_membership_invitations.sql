create table merchant_membership_invitations (
    id bigserial primary key,
    merchant_id bigint not null,
    issued_by varchar(120) not null,
    target_actor_id varchar(120) not null,
    target_role varchar(30) not null,
    token_digest bytea not null unique,
    created_at timestamp with time zone not null default statement_timestamp(),
    expires_at timestamp with time zone not null default (statement_timestamp() + interval '24 hours'),
    accepted_at timestamp with time zone,
    constraint fk_merchant_invitation_issuer foreign key (merchant_id, issued_by)
        references merchant_memberships (merchant_id, actor_id),
    constraint ck_merchant_invitation_role check (target_role in ('VIEWER', 'OPERATOR')),
    constraint ck_merchant_invitation_digest check (octet_length(token_digest) = 32),
    constraint ck_merchant_invitation_expiry check (expires_at > created_at
        and (accepted_at is null or (accepted_at >= created_at and accepted_at < expires_at)))
);

create index idx_merchant_invitation_pending_target
    on merchant_membership_invitations (merchant_id, target_actor_id, expires_at)
    where accepted_at is null;

alter table merchant_membership_audit drop constraint ck_membership_audit_action;
alter table merchant_membership_audit add constraint ck_membership_audit_action
    check (action in ('OPERATOR_BOOTSTRAPPED', 'MEMBERSHIP_REVOKED', 'INVITATION_ACCEPTED'));
