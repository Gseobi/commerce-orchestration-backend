package io.github.gseobi.commerce.orchestration.notification.api;

public interface TenantStockShortageNotifications {

    void accept(Crossing crossing);

    record Crossing(long merchantId, long storeId, long orderId, long skuId,
            long movementId, long threshold, long availableBefore, long availableAfter) {}
}
