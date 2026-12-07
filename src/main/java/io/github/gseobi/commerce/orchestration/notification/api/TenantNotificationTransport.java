package io.github.gseobi.commerce.orchestration.notification.api;

import java.util.UUID;

/** Tenant delivery adapters resolve the exact supplied recipient reference within the merchant scope. */
public interface TenantNotificationTransport {

    Outcome send(Delivery request);

    record Delivery(long merchantId, long notificationId, long orderId, long settlementId,
            String templateKey, String requestKey, UUID recipientReference) {
    }

    enum Outcome {
        ACCEPTED,
        RETRYABLE_NOT_ACCEPTED,
        PERMANENTLY_REJECTED,
        UNKNOWN
    }
}
