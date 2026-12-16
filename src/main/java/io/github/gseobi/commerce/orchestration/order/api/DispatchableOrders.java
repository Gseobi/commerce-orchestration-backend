package io.github.gseobi.commerce.orchestration.order.api;

import java.util.Map;

public interface DispatchableOrders {
    record Allocation(long storeId, Map<Long, Integer> quantities) {}

    /** Requires an authorized merchant and an open write transaction. */
    Allocation lock(long merchantId, long orderId);
}
