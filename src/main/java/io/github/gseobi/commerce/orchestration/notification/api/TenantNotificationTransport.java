package io.github.gseobi.commerce.orchestration.notification.api;

/** Tenant delivery adapters resolve a recipient within the supplied merchant scope. */
public interface TenantNotificationTransport {

    Outcome send(Delivery request);

    record Delivery(long merchantId, long notificationId, long orderId, long settlementId,
            String templateKey, String requestKey) {
    }

    enum Outcome {
        ACCEPTED,
        RETRYABLE_NOT_ACCEPTED,
        PERMANENTLY_REJECTED,
        UNKNOWN
    }
}
