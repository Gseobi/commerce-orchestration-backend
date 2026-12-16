package io.github.gseobi.commerce.orchestration.inventory.service;

import io.github.gseobi.commerce.orchestration.inventory.api.CommittedInventory;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class CommittedInventoryQuery implements CommittedInventory {
    private final JdbcTemplate jdbc;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Long, Integer> lockedQuantities(long merchantId, long storeId, long orderId) {
        Map<Long, Integer> items = new HashMap<>();
        jdbc.query("""
                select i.sku_id, i.quantity from inventory_reservation_batches b
                join inventory_reservation_items i using (merchant_id, store_id, order_id)
                where b.merchant_id = ? and b.store_id = ? and b.order_id = ? and b.status = 'COMMITTED'
                order by i.sku_id for share of b, i
                """, rs -> { items.put(rs.getLong(1), rs.getInt(2)); }, merchantId, storeId, orderId);
        return Map.copyOf(items);
    }
}
