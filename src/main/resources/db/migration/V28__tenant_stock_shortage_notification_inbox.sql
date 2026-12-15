create table stock_shortage_notification_inbox (
    movement_id bigint primary key references inventory_shortage_events (movement_id),
    received_at timestamptz not null default statement_timestamp()
);
