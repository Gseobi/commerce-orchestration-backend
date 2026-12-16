package io.github.gseobi.commerce.orchestration.notification.api;

import java.util.List;

public interface StockWebhookReviews {

    /** The caller must authorize merchant READ access before querying. */
    List<Entry> findAfter(long merchantId, long afterMovementId);

    /** Caller must supply an authorized WRITE scope and authenticated actor. Never redelivers. */
    boolean acknowledge(long merchantId, long movementId, String actorId);

    record Entry(long movementId, String status, int attempts, String failureCode) {}
}
