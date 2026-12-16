package io.github.gseobi.commerce.orchestration.notification.api;

import java.util.List;

public interface StockWebhookReviews {

    /** The caller must authorize merchant READ access before querying. */
    List<Entry> findAfter(long merchantId, long afterMovementId);

    record Entry(long movementId, String status, int attempts, String failureCode) {}
}
