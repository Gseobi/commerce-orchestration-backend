package io.github.gseobi.commerce.orchestration.payment.api;

import java.math.BigDecimal;
import java.util.Optional;

/** Trusted adapter SPI. Verify an authoritative provider approval and its merchant/payment binding, never caller claims. */
public interface TenantPaymentApprovalVerifier {

    Optional<Evidence> verify(Candidate candidate);

    /** The default preserves the approval-only verifier contract. */
    default Outcome verifyOutcome(Candidate candidate) {
        return verify(candidate).<Outcome>map(approval -> approval).orElse(Unknown.UNRESOLVED);
    }

    sealed interface Outcome permits Evidence, DefinitiveFailure, Unknown {
    }

    /** Only authoritative evidence that no approval occurred can produce this outcome. */
    record DefinitiveFailure(Candidate binding) implements Outcome {
    }

    enum Unknown implements Outcome {
        UNRESOLVED
    }

    record Candidate(long merchantId, long orderId, long paymentId, BigDecimal amount, String currency) {
    }

    record Evidence(Candidate binding, String providerTransactionId) implements Outcome {

        @Override
        public String toString() {
            return "Evidence[redacted]";
        }
    }
}
