create table tenant_consumer_failures (
    topic varchar(249) not null,
    partition_id integer not null check (partition_id >= 0),
    record_offset bigint not null check (record_offset >= 0),
    failure_type varchar(255) not null,
    recorded_at timestamptz not null default statement_timestamp(),
    primary key (topic, partition_id, record_offset)
);
