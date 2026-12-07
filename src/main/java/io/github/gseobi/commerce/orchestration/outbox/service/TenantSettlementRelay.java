package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.config.OutboxProperties;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxEventPublisher;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishMessage;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishResult;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
class TenantSettlementRelay {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final OutboxEventPublisher publisher;
    private final OutboxProperties properties;

    boolean publishNext() {
        return Boolean.TRUE.equals(transactions.execute(tx -> jdbc.query("""
                select id, order_id, payload, retry_count from outbox_events
                where ownership_mode = 'TENANT' and topic = ?
                  and status in ('READY', 'RETRY_WAIT') and next_attempt_at <= current_timestamp
                order by next_attempt_at, id limit 1 for update skip locked
                """, (rs, row) -> new Delivery(rs.getLong("id"), rs.getLong("order_id"),
                rs.getString("payload"), rs.getInt("retry_count")), TenantSettlementEvent.TOPIC)
                .stream().findFirst().map(delivery -> {
                    var result = publisher.publish(new OutboxPublishMessage(delivery.orderId(),
                            TenantSettlementEvent.TOPIC, "TENANT_SETTLEMENT_REQUESTED", delivery.payload()));
                    finish(delivery, result);
                    return true;
                }).orElse(false)));
    }

    private void finish(Delivery delivery, OutboxPublishResult result) {
        if (result.isSuccess()) {
            jdbc.update("""
                    update outbox_events set status = 'PUBLISHED', published_at = current_timestamp,
                        updated_at = current_timestamp, next_attempt_at = null, failure_code = null
                    where id = ?
                    """, delivery.id());
            return;
        }
        int attempts = delivery.retryCount() + 1;
        boolean exhausted = attempts >= properties.maxRetryCount();
        long delay = Math.min(properties.maxBackoff().toMillis(), Math.round(properties.initialBackoff().toMillis()
                * Math.pow(properties.backoffMultiplier(), attempts - 1)));
        jdbc.update("""
                update outbox_events set status = ?, retry_count = ?, failure_code = ?,
                    dead_lettered_at = case when ? then current_timestamp else null end,
                    next_attempt_at = case when ? then null else current_timestamp + (? * interval '1 millisecond') end,
                    updated_at = current_timestamp
                where id = ?
                """, exhausted ? "DEAD_LETTER" : "RETRY_WAIT", attempts, result.failureCode(), exhausted,
                exhausted, delay, delivery.id());
    }

    record Delivery(long id, long orderId, String payload, int retryCount) {
    }
}
