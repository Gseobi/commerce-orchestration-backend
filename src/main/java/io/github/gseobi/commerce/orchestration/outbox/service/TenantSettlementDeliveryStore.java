package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishResult;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementDeadLetterQuery;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementRecovery;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
class TenantSettlementDeliveryStore implements TenantSettlementRecovery, TenantSettlementDeadLetterQuery {

    private final JdbcTemplate jdbc;
    private final long leaseMillis;

    TenantSettlementDeliveryStore(JdbcTemplate jdbc,
            @Value("${app.tenant-settlement.lease:90s}") Duration lease) {
        this.jdbc = jdbc;
        this.leaseMillis = lease.toMillis();
        if (leaseMillis <= 0) {
            throw new IllegalArgumentException("Tenant settlement lease must be positive");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Delivery> claim() {
        return jdbc.query("""
                with candidate as (
                    select id from outbox_events
                    where ownership_mode = 'TENANT' and topic = ?
                      and ((status in ('READY', 'RETRY_WAIT') and next_attempt_at <= current_timestamp)
                           or (status = 'PROCESSING' and lease_until <= current_timestamp))
                    order by coalesce(lease_until, next_attempt_at), id
                    limit 1 for update skip locked
                )
                update outbox_events event set status = 'PROCESSING', version = version + 1,
                    lease_until = current_timestamp + (? * interval '1 millisecond'),
                    last_attempt_at = current_timestamp, updated_at = current_timestamp
                from candidate where event.id = candidate.id
                returning event.id, event.order_id, event.payload, event.retry_count, event.version
                """, (rs, row) -> new Delivery(rs.getLong("id"), rs.getLong("order_id"),
                rs.getString("payload"), rs.getInt("retry_count"), rs.getLong("version")),
                TenantSettlementEvent.TOPIC, leaseMillis).stream().findFirst();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean finish(Delivery delivery, OutboxPublishResult result, boolean exhausted, long delayMillis) {
        boolean success = result.isSuccess();
        String status = success ? "PUBLISHED" : exhausted ? "DEAD_LETTER" : "RETRY_WAIT";
        return jdbc.update("""
                update outbox_events set status = ?, retry_count = retry_count + ?,
                    failure_code = ?, lease_until = null,
                    published_at = case when ? then current_timestamp else null end,
                    dead_lettered_at = case when ? then current_timestamp else null end,
                    next_attempt_at = case when ? then current_timestamp + (? * interval '1 millisecond') else null end,
                    updated_at = current_timestamp
                where id = ? and ownership_mode = 'TENANT' and topic = ? and status = 'PROCESSING'
                  and version = ? and lease_until > current_timestamp
                """, status, success ? 0 : 1, result.failureCode(), success, !success && exhausted,
                !success && !exhausted, delayMillis, delivery.id(), TenantSettlementEvent.TOPIC,
                delivery.version()) == 1;
    }

    @Override
    @Transactional
    public boolean requeue(long merchantId, long outboxId, long expectedVersion) {
        return requeueAndGetOrderId(merchantId, outboxId, expectedVersion).isPresent();
    }

    @Override
    @Transactional
    public OptionalLong requeueAndGetOrderId(long merchantId, long outboxId, long expectedVersion) {
        return jdbc.query("""
                update outbox_events
                set status = 'READY', version = version + 1, retry_count = 0,
                    next_attempt_at = current_timestamp, updated_at = current_timestamp,
                    lease_until = null, last_attempt_at = null, dead_lettered_at = null, failure_code = null
                where id = ? and merchant_id = ? and ownership_mode = 'TENANT'
                  and topic = ? and event_type = 'TENANT_SETTLEMENT_REQUESTED'
                  and status = 'DEAD_LETTER' and version = ?
                returning order_id
                """, (rs, row) -> rs.getLong("order_id"), outboxId, merchantId,
                TenantSettlementEvent.TOPIC, expectedVersion).stream().mapToLong(Long::longValue).findFirst();
    }

    @Override
    public List<DeadLetter> findAfter(long merchantId, long afterOutboxId) {
        return jdbc.query("""
                select id, version, failure_code
                from outbox_events
                where ownership_mode = 'TENANT' and merchant_id = ?
                  and topic = ? and event_type = 'TENANT_SETTLEMENT_REQUESTED'
                  and status = 'DEAD_LETTER' and id > ?
                order by id
                limit 100
                """, (rs, row) -> new DeadLetter(rs.getLong("id"), rs.getLong("version"),
                rs.getString("failure_code")), merchantId, TenantSettlementEvent.TOPIC, afterOutboxId);
    }

    record Delivery(long id, long orderId, String payload, int retryCount, long version) {
    }
}
