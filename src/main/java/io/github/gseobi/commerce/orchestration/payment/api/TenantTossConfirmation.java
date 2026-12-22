package io.github.gseobi.commerce.orchestration.payment.api;

import java.util.UUID;

/** Only a trusted checkout coordinator may pass the authenticated merchant and payment identifiers. */
public interface TenantTossConfirmation {
    enum Result { REJECTED, LOOKUP_REQUIRED }

    Result submit(long merchantId, long orderId, long paymentId, UUID requestId, String paymentKey);
}
