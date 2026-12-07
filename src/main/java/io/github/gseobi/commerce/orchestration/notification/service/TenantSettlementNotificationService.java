package io.github.gseobi.commerce.orchestration.notification.service;

import io.github.gseobi.commerce.orchestration.notification.api.TenantSettlementNotification;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class TenantSettlementNotificationService implements TenantSettlementNotification {

    private final JdbcTemplate jdbc;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(long merchantId, long orderId, long settlementId) {
        jdbc.update("""
                insert into notification_events (ownership_mode, merchant_id, order_id, source_settlement_id,
                    event_type, template_key, status, created_at, updated_at)
                values ('TENANT', ?, ?, ?, 'SETTLEMENT_REQUESTED', 'tenant.settlement-requested.v1',
                    'READY', current_timestamp, current_timestamp)
                on conflict (merchant_id, source_settlement_id, event_type)
                    where ownership_mode = 'TENANT' and source_settlement_id is not null
                    do nothing
                """, merchantId, orderId, settlementId);
    }
}
