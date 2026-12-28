-- No row means delivery is unrestricted. Pin the validated merchant zone at opt-in.
create table tenant_notification_quiet_hours (
    merchant_id bigint primary key references merchants(id),
    zone_name varchar(64) not null,
    starts_at time not null,
    ends_at time not null,
    check (starts_at <> ends_at and starts_at < time '24:00' and ends_at < time '24:00')
);

-- Compare local wall times. Both occurrences of a repeated hour follow the same rule.
create function tenant_notification_quiet_at(moment timestamptz, zone_name text, starts_at time, ends_at time)
returns boolean language sql stable strict as $$
    select case when starts_at < ends_at
        then local_wall >= starts_at and local_wall < ends_at
        else local_wall >= starts_at or local_wall < ends_at
    end from (select (moment at time zone zone_name)::time as local_wall) wall
$$;

-- A changed merchant zone requires reconfiguration before delivery can resume.
create view tenant_notification_paused as
    select q.merchant_id from tenant_notification_quiet_hours q
    join merchants m on m.id = q.merchant_id
    where m.timezone <> q.zone_name
       or tenant_notification_quiet_at(statement_timestamp(), q.zone_name, q.starts_at, q.ends_at);
