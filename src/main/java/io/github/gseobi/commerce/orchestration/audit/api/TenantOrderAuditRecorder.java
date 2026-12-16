package io.github.gseobi.commerce.orchestration.audit.api;

/** Internal transaction participant for committed tenant order events. */
public interface TenantOrderAuditRecorder {

    void recordPaymentPrepared(long merchantId, long orderId);

    void recordPaymentApproved(long merchantId, long orderId);

    void recordPaymentFailed(long merchantId, long orderId);

    void recordStockShortageRequeued(long merchantId, long orderId, long outboxId, long deadLetterVersion, String actorId);

    void recordSettlementRequeued(long merchantId, long orderId, long outboxId, long deadLetterVersion, String actorId);
}
