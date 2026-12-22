package io.github.gseobi.commerce.orchestration.inventory.service;

import io.github.gseobi.commerce.orchestration.inventory.api.InventoryOverview;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class InventoryOverviewService implements InventoryOverview {
    private final JdbcClient jdbc;

    @Override
    public Totals current(long merchantId) {
        return jdbc.sql("""
                select (
                    select coalesce(sum(i.quantity::numeric), 0)
                    from inventory_reservation_batches b
                    join inventory_reservation_items i using (merchant_id, store_id, order_id)
                    where b.merchant_id = :merchant and b.status = 'RESERVED'
                ) as units, (
                    select count(*)
                    from inventory_shortage_thresholds t
                    join inventory_stock_balances s using (merchant_id, store_id, sku_id)
                    where t.merchant_id = :merchant and s.on_hand - s.reserved <= t.threshold
                ) as shortages
                """).param("merchant", merchantId)
                .query((rs, index) -> new Totals(rs.getBigDecimal("units").toPlainString(),
                        rs.getLong("shortages"))).single();
    }
}
