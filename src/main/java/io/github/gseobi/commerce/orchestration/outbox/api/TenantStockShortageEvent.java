package io.github.gseobi.commerce.orchestration.outbox.api;

/** A reservation crossing, identified by movementId even for multi-SKU orders. */
public record TenantStockShortageEvent(long merchantId, long storeId, long orderId, long skuId,
        long movementId, long threshold, long availableBefore, long availableAfter) {

    public static final String TOPIC = "commerce.tenant.stock.shortage";
    public static final String TYPE = "TENANT_STOCK_SHORTAGE";

    public TenantStockShortageEvent {
        if (merchantId <= 0 || storeId <= 0 || orderId <= 0 || skuId <= 0 || movementId <= 0
                || availableAfter < 0 || availableAfter > threshold || threshold >= availableBefore) {
            throw new IllegalArgumentException("Expected a scoped downward threshold crossing");
        }
    }
}
