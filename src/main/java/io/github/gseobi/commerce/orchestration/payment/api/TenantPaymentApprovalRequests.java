package io.github.gseobi.commerce.orchestration.payment.api;

import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialScope;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings.Unavailable;
import java.math.BigDecimal;
import java.util.UUID;

/** Internal route binding for an already-authorized merchant and a prepared payment. */
public interface TenantPaymentApprovalRequests {

    Result bindForApproval(ProviderCredentialScope scope, long orderId, long paymentId);

    sealed interface Result permits Bound, Rejected, ProviderUnavailable {
    }

    record Bound(ProviderCredentialScope scope, long orderId, long paymentId, UUID requestId,
                 UUID credentialReference, BigDecimal amount, String currency) implements Result {

        @Override
        public String toString() {
            return "Bound[redacted]";
        }
    }

    enum Rejected implements Result {
        PAYMENT_NOT_READY,
        ROUTE_CONFLICT
    }

    record ProviderUnavailable(Unavailable reason) implements Result {
    }
}
