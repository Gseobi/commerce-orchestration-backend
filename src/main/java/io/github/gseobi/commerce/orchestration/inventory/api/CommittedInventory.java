package io.github.gseobi.commerce.orchestration.inventory.api;

import java.util.Map;

public interface CommittedInventory {
    Map<Long, Integer> lockedQuantities(long merchantId, long storeId, long orderId);
}
