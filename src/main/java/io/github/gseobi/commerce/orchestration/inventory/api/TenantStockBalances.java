package io.github.gseobi.commerce.orchestration.inventory.api;

import java.util.Optional;

/** Internal use only. The caller must authorize the merchant scope before invoking this contract. */
public interface TenantStockBalances {

    /** Opens a scoped balance once. Returns false for an existing balance or unavailable SKU. */
    boolean open(long merchantId, long storeId, long skuId, long initialOnHand);

    /** An absent balance has no available quantity and is never opened implicitly. */
    Optional<StockBalance> find(long merchantId, long storeId, long skuId);

    Optional<Availability> availability(long merchantId, long storeId, long skuId);

    record Availability(long onHand, long reserved, long available, Long threshold, boolean shortage) {}

    record StockBalance(long onHand, long reserved) {

        public long available() {
            return onHand - reserved;
        }
    }
}
