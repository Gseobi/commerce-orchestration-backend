-- Operations only. No payload, offset changes or replay.
select recorded_at, topic, partition_id, record_offset, failure_type
from pending_consumer_failures
order by recorded_at, topic, partition_id, record_offset
limit 50;
