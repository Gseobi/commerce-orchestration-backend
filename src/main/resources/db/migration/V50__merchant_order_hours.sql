create table merchant_order_hours (
    merchant_id bigint not null references merchants(id),
    version bigint not null check (version > 0),
    enabled boolean not null,
    weekdays text not null,
    opens varchar(5) not null,
    closes varchar(5) not null,
    holidays text not null,
    changed_by text not null,
    changed_at timestamptz not null default statement_timestamp(),
    primary key (merchant_id, version)
);
