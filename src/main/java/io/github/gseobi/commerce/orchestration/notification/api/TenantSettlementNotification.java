package io.github.gseobi.commerce.orchestration.notification.api;

/** Writes the notification intent in the transaction that creates the settlement request. */
public interface TenantSettlementNotification {

    void enqueue(long merchantId, long orderId, long settlementId);
}
