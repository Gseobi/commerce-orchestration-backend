package io.github.gseobi.commerce.orchestration.outbox.api;

/** Internal requeue boundary. Callers supply an authorized merchant scope. */
public interface TenantSettlementRecovery {

    /** Requeues the observed dead-letter version once. Returns false when no eligible row matches. */
    boolean requeue(long merchantId, long outboxId, long expectedVersion);
}
