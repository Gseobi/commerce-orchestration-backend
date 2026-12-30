package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishResult;
import java.time.Duration;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

abstract class TenantDeliveryStore {

    protected final JdbcTemplate jdbc;
    private final String topic;
    private final String eventType;
    private final long leaseMillis;

    TenantDeliveryStore(JdbcTemplate jdbc, Duration lease, String topic, String eventType) {
        this.jdbc = jdbc;
        this.topic = topic;
        this.eventType = eventType;
        this.leaseMillis = lease.toMillis();
        if (leaseMillis <= 0) {
            throw new IllegalArgumentException("Tenant delivery lease must be positive");
        }
    }

    String topic() { return topic; }

    String eventType() { return eventType; }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Delivery> claim() {
        return jdbc.query("""
                with candidate as (
                    select id from outbox_events
                    where ownership_mode = 'TENANT' and topic = ? and event_type = ?
                      and ((status in ('READY', 'RETRY_WAIT') and next_attempt_at <= current_timestamp)
                           or (status = 'PROCESSING' and lease_until <= current_timestamp))
                    order by coalesce(lease_until, next_attempt_at), id
                    limit 1 for update skip locked
                )
                update outbox_events event set status = 'PROCESSING', version = version + 1,
                    lease_until = current_timestamp + (? * interval '1 millisecond'),
                    last_attempt_at = current_timestamp, updated_at = current_timestamp
                from candidate where event.id = candidate.id
                returning event.id, event.merchant_id, event.order_id, event.payload, event.retry_count, event.version
                """, (rs, row) -> new Delivery(rs.getLong("id"), rs.getLong("merchant_id"), rs.getLong("order_id"),
                rs.getString("payload"), rs.getInt("retry_count"), rs.getLong("version")),
                topic, eventType, leaseMillis).stream().findFirst();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean finish(Delivery delivery, OutboxPublishResult result, boolean exhausted, long delayMillis) {
        return updateLease(delivery, result, exhausted, delayMillis);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean quarantine(Delivery delivery) {
        // No broker call occurred. Never apply the settlement retry policy to invalid routing data.
        return updateLease(delivery, OutboxPublishResult.failure("INVALID_EVENT_SCOPE", null), true, 0);
    }

    private boolean updateLease(Delivery delivery, OutboxPublishResult result, boolean exhausted, long delayMillis) {
        boolean success = result.isSuccess();
        String status = success ? "PUBLISHED" : exhausted ? "DEAD_LETTER" : "RETRY_WAIT";
        return jdbc.update("""
                update outbox_events set status = ?, retry_count = retry_count + ?,
                    failure_code = ?, lease_until = null,
                    published_at = case when ? then current_timestamp else null end,
                    dead_lettered_at = case when ? then current_timestamp else null end,
                    next_attempt_at = case when ? then current_timestamp + (? * interval '1 millisecond') else null end,
                    updated_at = current_timestamp
                where id = ? and ownership_mode = 'TENANT' and topic = ? and event_type = ? and status = 'PROCESSING'
                  and merchant_id = ? and order_id = ? and version = ? and lease_until > current_timestamp
                """, status, success ? 0 : 1, result.failureCode(), success, !success && exhausted,
                !success && !exhausted, delayMillis, delivery.id(), topic, eventType,
                delivery.merchantId(), delivery.orderId(), delivery.version()) == 1;
    }

    record Delivery(long id, long merchantId, long orderId, String payload, int retryCount, long version) {
    }
}
