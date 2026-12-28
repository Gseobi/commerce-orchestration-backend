-- Append-only observations, never a payment or order state transition.
create table legacy_payment_reviews (
    request_id uuid primary key,
    ownership_mode varchar(10) not null default 'LEGACY' check (ownership_mode = 'LEGACY'),
    order_id bigint not null,
    state_since timestamp not null,
    review_reason text not null check (review_reason in
        ('APPROVAL_IN_FLIGHT', 'APPROVAL_UNKNOWN', 'CANCELLATION_UNKNOWN')),
    total_amount numeric(18, 2) not null,
    currency varchar(10) not null,
    operator_id uuid not null,
    evidence_id uuid not null,
    finding text not null check (finding in ('INCONCLUSIVE', 'MATCH', 'MISMATCH')),
    reviewed_at timestamptz not null default statement_timestamp(),
    foreign key (ownership_mode, order_id) references orders(ownership_mode, id)
);

create index ix_legacy_reviews_history on legacy_payment_reviews(order_id, reviewed_at);
create trigger freeze_legacy_payment_reviews before update or delete on legacy_payment_reviews
    for each row execute function reject_recovery_mutation();
