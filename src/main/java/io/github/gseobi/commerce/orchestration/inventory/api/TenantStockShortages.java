package io.github.gseobi.commerce.orchestration.inventory.api;

import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;

/** Internal contract. Callers must authorize merchant scope before invoking it. */
public interface TenantStockShortages {

    /** Sets a non-negative threshold for an existing balance; does not create a retrospective event. */
    boolean configure(long merchantId, long storeId, long skuId, long threshold);

    /** Stops future detection, preserving existing history. */
    boolean disable(long merchantId, long storeId, long skuId);

    OptionalLong threshold(long merchantId, long storeId, long skuId);

    /** Returns at most 100 immutable snapshots in ascending movement-ID order, exclusively after the cursor. */
    List<Shortage> history(long merchantId, long storeId, long skuId, long afterMovementId, int limit);

    record Shortage(long movementId, long orderId, long threshold,
                    long availableBefore, long availableAfter, Instant createdAt) {}
}
