package io.github.gseobi.commerce.orchestration.shipping.api;

/** Internal preflight only. No result is a dispatch permit or a reusable approval. */
public interface RedispatchReview {
    enum Result { BLOCKED, MANUAL_REVIEW, ELIGIBLE_FOR_APPROVAL }

    Result assess(long merchantId, String trustedActor, long orderId, long cancelledShipmentId);
}
