package io.github.gseobi.commerce.orchestration.inventory.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockReservations;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderStoreAccess;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class TenantStockReservationService implements TenantStockReservations {

    private enum State { RESERVED, RELEASED, COMMITTED }

    private record Batch(long storeId, State state) {}

    private final OrderStoreAccess stores;
    private final JdbcClient jdbc;
    private final TenantStockShortageService shortages;

    @Override
    public void reserve(long merchantId, long storeId, long orderId, List<Demand> demands) {
        validateScope(merchantId, orderId);
        if (storeId <= 0) {
            throw new IllegalArgumentException("Store ID must be positive");
        }
        var sorted = normalize(demands);
        stores.lockActiveStore(merchantId, storeId);
        int created = scoped("""
                insert into inventory_reservation_batches (merchant_id, order_id, store_id)
                values (:merchantId, :orderId, :storeId)
                on conflict (merchant_id, order_id) do nothing
                """, merchantId, orderId)
                .param("storeId", storeId)
                .update();

        if (created == 0) {
            Batch existing = lockBatch(merchantId, orderId).orElseThrow(TenantStockReservationService::invalidReservation);
            if (existing.storeId() != storeId || existing.state() != State.RESERVED
                    || !reservedDemand(merchantId, orderId).equals(sorted)) {
                throw invalidReservation();
            }
            return;
        }

        for (Demand demand : sorted) {
            int changed = stockScoped("""
                    update inventory_stock_balances
                    set reserved = reserved + :quantity
                    where merchant_id = :merchantId and store_id = :storeId and sku_id = :skuId
                        and on_hand - reserved >= :quantity
                    """, merchantId, storeId, demand).update();
            if (changed != 1) {
                throw new BusinessException(ErrorCode.INSUFFICIENT_STOCK);
            }
            scoped("""
                    insert into inventory_reservation_items (merchant_id, order_id, store_id, sku_id, quantity)
                    values (:merchantId, :orderId, :storeId, :skuId, :quantity)
                    """, merchantId, orderId)
                    .param("storeId", storeId)
                    .param("skuId", demand.skuId())
                    .param("quantity", demand.quantity())
                    .update();
            long movementId = appendMovement(merchantId, orderId, demand, State.RESERVED);
            shortages.recordCrossing(merchantId, storeId, orderId, demand.skuId(), movementId, demand.quantity());
        }
    }

    @Override
    public boolean hasActiveReservation(long merchantId, long orderId, List<Demand> expected) {
        validateScope(merchantId, orderId);
        var sorted = normalize(expected);
        return lockBatch(merchantId, orderId)
                .filter(batch -> batch.state() == State.RESERVED)
                .map(batch -> reservedDemand(merchantId, orderId).equals(sorted))
                .orElse(false);
    }

    @Override
    public boolean release(long merchantId, long orderId) {
        return settle(merchantId, orderId, State.RELEASED);
    }

    @Override
    public boolean commit(long merchantId, long orderId) {
        return settle(merchantId, orderId, State.COMMITTED);
    }

    private boolean settle(long merchantId, long orderId, State next) {
        validateScope(merchantId, orderId);
        var existing = lockBatch(merchantId, orderId);
        if (existing.isEmpty() || existing.get().state() == next) {
            return false;
        }
        Batch batch = existing.get();
        if (batch.state() != State.RESERVED) {
            throw invalidReservation();
        }

        for (Demand demand : reservedDemand(merchantId, orderId)) {
            int changed = stockScoped("""
                    update inventory_stock_balances
                    set reserved = reserved - :quantity, on_hand = on_hand - :onHandDelta
                    where merchant_id = :merchantId and store_id = :storeId and sku_id = :skuId
                        and reserved >= :quantity
                    """, merchantId, batch.storeId(), demand)
                    .param("onHandDelta", next == State.COMMITTED ? demand.quantity() : 0L)
                    .update();
            if (changed != 1) {
                throw invalidReservation();
            }
            appendMovement(merchantId, orderId, demand, next);
        }

        scoped("""
                update inventory_reservation_batches set status = :status
                where merchant_id = :merchantId and order_id = :orderId
                """, merchantId, orderId)
                .param("status", next.name())
                .update();
        return true;
    }

    private Optional<Batch> lockBatch(long merchantId, long orderId) {
        return scoped("""
                select store_id, status from inventory_reservation_batches
                where merchant_id = :merchantId and order_id = :orderId
                for update
                """, merchantId, orderId)
                .query((row, index) -> new Batch(row.getLong("store_id"), State.valueOf(row.getString("status"))))
                .optional();
    }

    private List<Demand> reservedDemand(long merchantId, long orderId) {
        return scoped("""
                select sku_id, quantity from inventory_reservation_items
                where merchant_id = :merchantId and order_id = :orderId order by sku_id
                """, merchantId, orderId)
                .query((row, index) -> new Demand(row.getLong("sku_id"), row.getLong("quantity")))
                .list();
    }

    private long appendMovement(long merchantId, long orderId, Demand demand, State state) {
        return scoped("""
                insert into inventory_stock_movements (merchant_id, order_id, sku_id, quantity, movement_kind)
                values (:merchantId, :orderId, :skuId, :quantity, :movementKind)
                returning id
                """, merchantId, orderId)
                .param("skuId", demand.skuId())
                .param("quantity", demand.quantity())
                .param("movementKind", state.name())
                .query(Long.class).single();
    }

    private JdbcClient.StatementSpec scoped(String sql, long merchantId, long orderId) {
        return jdbc.sql(sql).param("merchantId", merchantId).param("orderId", orderId);
    }

    private JdbcClient.StatementSpec stockScoped(String sql, long merchantId, long storeId, Demand demand) {
        return jdbc.sql(sql).param("merchantId", merchantId).param("storeId", storeId)
                .param("skuId", demand.skuId()).param("quantity", demand.quantity());
    }

    private static List<Demand> normalize(List<Demand> demands) {
        if (demands == null || demands.isEmpty() || demands.size() > 100 || demands.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Stock demand must contain 1 to 100 items");
        }
        var sorted = new TreeMap<Long, Demand>();
        for (Demand demand : demands) {
            if (sorted.putIfAbsent(demand.skuId(), demand) != null) {
                throw new IllegalArgumentException("Stock demand must contain each SKU only once");
            }
        }
        return List.copyOf(sorted.values());
    }

    private static void validateScope(long merchantId, long orderId) {
        if (merchantId <= 0 || orderId <= 0) {
            throw new IllegalArgumentException("Merchant and order IDs must be positive");
        }
    }

    private static BusinessException invalidReservation() {
        return new BusinessException(ErrorCode.INVALID_STOCK_RESERVATION);
    }
}
