package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementDeadLetterQuery;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementRecovery;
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
