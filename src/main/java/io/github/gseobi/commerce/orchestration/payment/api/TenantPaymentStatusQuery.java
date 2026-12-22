package io.github.gseobi.commerce.orchestration.payment.api;

import java.util.Optional;

/** Internal local payment read after the caller verifies the parent order. */
public interface TenantPaymentStatusQuery {
    Optional<String> findLatestStatus(long merchantId, long orderId);
}
