alter table merchant_membership_invitations
    add column cancelled_at timestamp with time zone,
    add column cancelled_by varchar(120),
    add constraint fk_merchant_invitation_canceller foreign key (merchant_id, cancelled_by)
        references merchant_memberships (merchant_id, actor_id),
    add constraint ck_merchant_invitation_cancellation check (
        (cancelled_at is null and cancelled_by is null)
        or (cancelled_at is not null and cancelled_by is not null and accepted_at is null
            and cancelled_at >= created_at and cancelled_at < expires_at)
    );

drop index idx_merchant_invitation_pending_target;
create index idx_merchant_invitation_pending_target
    on merchant_membership_invitations (merchant_id, target_actor_id, expires_at)
    where accepted_at is null and cancelled_at is null;
