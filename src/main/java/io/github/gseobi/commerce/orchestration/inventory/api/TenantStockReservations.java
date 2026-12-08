package io.github.gseobi.commerce.orchestration.inventory.api;

import java.util.List;

/** Internal use only. The caller validates scope and controls the order transition in the same writable transaction. */
public interface TenantStockReservations {

    /**
     * Reserves the complete normalized demand of the persisted order lines. An exact replay while active is a no-op.
     * Missing balance, insufficient stock, changed demand, or a terminal reservation cannot create a partial reserve.
     */
    void reserve(long merchantId, long storeId, long orderId, List<Demand> demands);

    /** Locks the reservation and checks that it covers all expected order-line quantities. */
    boolean hasActiveReservation(long merchantId, long orderId, List<Demand> expected);

    /** Returns false for no reservation or an already released reservation. */
    boolean release(long merchantId, long orderId);

    /** Returns false for no reservation or an already committed reservation. */
    boolean commit(long merchantId, long orderId);

    record Demand(long skuId, long quantity) {

        public Demand {
            if (skuId <= 0 || quantity <= 0 || quantity > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("SKU ID and integer quantity must be positive");
            }
        }
    }
}
