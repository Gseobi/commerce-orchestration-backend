package io.github.gseobi.commerce.orchestration.notification.service;

import io.github.gseobi.commerce.orchestration.notification.api.TenantStockShortageNotifications;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class TenantStockShortageInbox implements TenantStockShortageNotifications {

    private final JdbcTemplate jdbc;

    @Override
    @Transactional
    public void accept(Crossing event) {
        // Only the immutable local snapshot is authoritative. Never trust tenant IDs from Kafka alone.
        jdbc.update("""
                insert into stock_shortage_notification_inbox (movement_id)
                select movement_id from inventory_shortage_events
                where movement_id = ? and merchant_id = ? and store_id = ? and order_id = ? and sku_id = ?
                  and threshold = ? and available_before = ? and available_after = ?
                on conflict (movement_id) do nothing
                """, event.movementId(), event.merchantId(), event.storeId(), event.orderId(), event.skuId(),
                event.threshold(), event.availableBefore(), event.availableAfter());
    }
}
