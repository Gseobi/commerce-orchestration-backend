package io.github.gseobi.commerce.orchestration.settlement.service;

import io.github.gseobi.commerce.orchestration.notification.api.TenantSettlementNotification;
import io.github.gseobi.commerce.orchestration.settlement.api.TenantSettlementRequests;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class TenantSettlementRequestService implements TenantSettlementRequests {

    private final JdbcTemplate jdbc;
    private final TenantSettlementNotification notifications;

    @Override
    @Transactional
    public void request(long merchantId, long orderId) {
        var inserted = jdbc.query("""
                insert into settlements (merchant_id, order_id, ownership_mode, status, created_at, updated_at, source_outbox_id)
                select event.merchant_id, event.order_id, 'TENANT', 'REQUESTED', current_timestamp, current_timestamp, event.id
                from outbox_events event
                join orders on orders.id = event.order_id and orders.merchant_id = event.merchant_id
                where event.ownership_mode = 'TENANT' and event.event_type = 'TENANT_SETTLEMENT_REQUESTED'
                  and event.merchant_id = ? and event.order_id = ? and orders.status = 'PAID'
                on conflict (source_outbox_id) do nothing
                returning id
                """, (rs, row) -> rs.getLong("id"), merchantId, orderId);
        inserted.forEach(settlementId -> notifications.enqueue(merchantId, orderId, settlementId));
    }
}
