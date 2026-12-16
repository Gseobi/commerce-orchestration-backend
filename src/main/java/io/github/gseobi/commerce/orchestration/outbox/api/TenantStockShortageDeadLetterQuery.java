package io.github.gseobi.commerce.orchestration.outbox.api;

import java.util.List;

public interface TenantStockShortageDeadLetterQuery {

    /** Lists up to 100 dead letters after the specified outbox ID in ascending order. */
    List<DeadLetter> findAfter(long merchantId, long afterOutboxId);

    record DeadLetter(long outboxId, long version, String failureCode) {
    }
}
