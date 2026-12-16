package io.github.gseobi.commerce.orchestration.admin.api;

public interface TenantStockShortageRecoveryApplication {

    /** The caller supplies a trusted actor identity from its authentication boundary. */
    boolean requeue(long merchantId, String trustedActorId, long outboxId, long expectedVersion);
}
