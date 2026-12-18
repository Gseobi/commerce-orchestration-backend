package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementDeadLetterQuery;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementRecovery;
import io.github.gseobi.commerce.orchestration.merchant.api.RecoveryDecision;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishResult;
import org.springframework.transaction.annotation.Propagation;
import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class TenantSettlementDeliveryStore extends TenantDeliveryStore implements TenantSettlementRecovery, TenantSettlementDeadLetterQuery {

    TenantSettlementDeliveryStore(JdbcTemplate jdbc,
            @Value("${app.tenant-settlement.lease:90s}") Duration lease) {
        super(jdbc, lease, TenantSettlementEvent.TOPIC, "TENANT_SETTLEMENT_REQUESTED");
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean finish(Delivery delivery, OutboxPublishResult result, boolean exhausted, long delayMillis) {
        if (result.isSuccess()) {
            return super.finish(delivery, result, exhausted, delayMillis);
        }
        var policy = jdbc.query("""
                select o.merchant_id, p.version, p.max_retries
                from outbox_events e join orders o on o.merchant_id = e.merchant_id and o.id = e.order_id
                join tenant_recovery_policies p
                  on p.merchant_id = o.merchant_id and p.version = o.recovery_policy_version
                where e.id = ? and e.order_id = ? and o.ownership_mode = 'TENANT'
                """, (rs, row) -> new RecoveryDecision.Snapshot(rs.getLong(1), rs.getLong(2), rs.getInt(3)),
                delivery.id(), delivery.orderId()).stream().findFirst();
        if (policy.isEmpty()) {
            return super.finish(delivery, result, exhausted, delayMillis);
        }
        // Settlement retries reuse the same outbox row and the consumer deduplicates the order.
        var decision = RecoveryDecision.evaluate(policy.get().merchantId(), policy.get(),
                RecoveryDecision.Failure.SETTLEMENT_PUBLISH_FAILED, delivery.retryCount(), true);
        boolean retry = decision.action() == RecoveryDecision.Action.RETRY;
        if (!super.finish(delivery, result, exhausted || !retry, delayMillis)) {
            return false;
        }
        jdbc.update("""
                insert into tenant_recovery_decisions(merchant_id, order_id, policy_version, failure,
                    retries_used, replay_safe, action, reason, actor_id)
                values (?, ?, ?, ?, ?, true, ?, ?, 'system:settlement-relay')
                """, decision.merchantId(), delivery.orderId(), decision.version(), decision.failure().name(),
                delivery.retryCount(), exhausted && retry ? "DEAD_LETTER" : decision.action().name(),
                exhausted && retry ? "GLOBAL_LIMIT_REACHED" : decision.reason().name());
        return true;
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
}
