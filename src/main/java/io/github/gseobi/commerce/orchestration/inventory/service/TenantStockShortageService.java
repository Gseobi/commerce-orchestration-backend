package io.github.gseobi.commerce.orchestration.inventory.service;

import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockShortages;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderStoreAccess;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantStockShortageEvent;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantStockShortageOutbox;
import java.util.List;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
class TenantStockShortageService implements TenantStockShortages {

    private final OrderStoreAccess stores;
    private final TenantStockShortageOutbox outbox;
    private final JdbcClient jdbc;

    @Override
    public boolean configure(long merchantId, long storeId, long skuId, long threshold) {
        if (threshold < 0) {
            throw new IllegalArgumentException("Stock shortage threshold must be non-negative");
        }
        checkScope(merchantId, storeId, skuId);
        if (!lockBalance(merchantId, storeId, skuId)) {
            return false;
        }
        scoped("""
                insert into inventory_shortage_thresholds (merchant_id, store_id, sku_id, threshold)
                values (:merchantId, :storeId, :skuId, :threshold)
                on conflict (merchant_id, store_id, sku_id) do update set threshold = excluded.threshold
                """, merchantId, storeId, skuId).param("threshold", threshold).update();
        return true;
    }

    @Override
    public boolean disable(long merchantId, long storeId, long skuId) {
        checkScope(merchantId, storeId, skuId);
        if (!lockBalance(merchantId, storeId, skuId)) {
            return false;
        }
        return scoped("""
                delete from inventory_shortage_thresholds
                where merchant_id = :merchantId and store_id = :storeId and sku_id = :skuId
                """, merchantId, storeId, skuId).update() == 1;
    }

    @Override
    public OptionalLong threshold(long merchantId, long storeId, long skuId) {
        checkScope(merchantId, storeId, skuId);
        var value = scoped("""
                select threshold from inventory_shortage_thresholds
                where merchant_id = :merchantId and store_id = :storeId and sku_id = :skuId
                """, merchantId, storeId, skuId).query(Long.class).optional();
        return value.map(OptionalLong::of).orElseGet(OptionalLong::empty);
    }

    @Override
    public List<Shortage> history(long merchantId, long storeId, long skuId, long afterMovementId, int limit) {
        if (afterMovementId < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("History requires a non-negative cursor and a limit from 1 to 100");
        }
        checkScope(merchantId, storeId, skuId);
        return scoped("""
                select movement_id, order_id, threshold, available_before, available_after, created_at
                from inventory_shortage_events
                where merchant_id = :merchantId and store_id = :storeId and sku_id = :skuId
                    and movement_id > :cursor
                order by movement_id limit :limit
                """, merchantId, storeId, skuId).param("cursor", afterMovementId).param("limit", limit)
                .query((row, index) -> new Shortage(row.getLong("movement_id"), row.getLong("order_id"),
                        row.getLong("threshold"), row.getLong("available_before"), row.getLong("available_after"),
                        row.getTimestamp("created_at").toInstant()))
                .list();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordCrossing(long merchantId, long storeId, long orderId, long skuId,
            long movementId, long quantity) {
        scoped("""
                insert into inventory_shortage_events
                    (movement_id, merchant_id, order_id, store_id, sku_id, threshold, available_before, available_after)
                select :movementId, b.merchant_id, :orderId, b.store_id, b.sku_id, t.threshold,
                    b.on_hand - b.reserved + :quantity, b.on_hand - b.reserved
                from inventory_stock_balances b
                join inventory_shortage_thresholds t using (merchant_id, store_id, sku_id)
                where b.merchant_id = :merchantId and b.store_id = :storeId and b.sku_id = :skuId
                    and b.on_hand - b.reserved + :quantity > t.threshold
                    and b.on_hand - b.reserved <= t.threshold
                returning threshold, available_before, available_after
                """, merchantId, storeId, skuId).param("movementId", movementId).param("orderId", orderId)
                .param("quantity", quantity)
                .query((row, index) -> new TenantStockShortageEvent(merchantId, storeId, orderId, skuId,
                        movementId, row.getLong("threshold"), row.getLong("available_before"),
                        row.getLong("available_after")))
                .optional().ifPresent(outbox::append);
    }

    private boolean lockBalance(long merchantId, long storeId, long skuId) {
        return scoped("""
                select sku_id from inventory_stock_balances
                where merchant_id = :merchantId and store_id = :storeId and sku_id = :skuId for update
                """, merchantId, storeId, skuId).query(Long.class).optional().isPresent();
    }

    private void checkScope(long merchantId, long storeId, long skuId) {
        if (merchantId <= 0 || storeId <= 0 || skuId <= 0) {
            throw new IllegalArgumentException("Stock scope identifiers must be positive");
        }
        stores.lockActiveStore(merchantId, storeId);
    }

    private JdbcClient.StatementSpec scoped(String sql, long merchantId, long storeId, long skuId) {
        return jdbc.sql(sql).param("merchantId", merchantId).param("storeId", storeId).param("skuId", skuId);
    }
}
