package io.github.gseobi.commerce.orchestration.outbox.api;

import java.util.OptionalLong;

/** Internal requeue boundary. Callers supply an authorized merchant scope. */

public interface TenantStockShortageRecovery {

    /** Requeues the observed dead-letter version once. Returns false when no eligible row matches. */
    boolean requeue(long merchantId, long outboxId, long expectedVersion);

    OptionalLong requeueAndGetOrderId(long merchantId, long outboxId, long expectedVersion);
}
