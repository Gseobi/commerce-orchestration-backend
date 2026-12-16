package io.github.gseobi.commerce.orchestration.admin.api;

import io.github.gseobi.commerce.orchestration.outbox.api.TenantStockShortageDeadLetterQuery.DeadLetter;
import java.util.List;

public interface TenantStockShortageDeadLetterApplication {

    /** Uses an actor from the caller's authentication boundary. Pass zero to read the first page. */
    List<DeadLetter> list(long merchantId, String trustedActorId, long afterOutboxId);
}
