create table stock_webhook_review_acknowledgments (
    movement_id bigint primary key references stock_shortage_notification_inbox(movement_id),
    actor_id varchar(120) not null check (length(btrim(actor_id)) > 0),
    acknowledged_at timestamptz not null default statement_timestamp()
);

create function prevent_webhook_ack_mutation() returns trigger language plpgsql as $$
begin
    raise exception 'Webhook review acknowledgments are append-only' using errcode = '23514';
end;
$$;

create trigger trg_webhook_ack_append_only before update or delete on stock_webhook_review_acknowledgments
    for each row execute function prevent_webhook_ack_mutation();
