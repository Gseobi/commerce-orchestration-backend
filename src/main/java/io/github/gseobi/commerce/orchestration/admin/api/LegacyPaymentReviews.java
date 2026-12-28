package io.github.gseobi.commerce.orchestration.admin.api;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/** Internal only. The caller must authorize a legacy operator and supply their trusted identity. */
public interface LegacyPaymentReviews {

    enum Reason { APPROVAL_IN_FLIGHT, APPROVAL_UNKNOWN, CANCELLATION_UNKNOWN }
    enum Finding { INCONCLUSIVE, MATCH, MISMATCH }
    enum Result { RECORDED, REPLAYED, NOT_ELIGIBLE }

    record Review(UUID requestId, long orderId, LocalDateTime stateSince, Reason reason,
                  BigDecimal amount, String currency, UUID evidenceId, Finding finding) {
        public Review {
            Objects.requireNonNull(requestId);
            Objects.requireNonNull(stateSince);
            Objects.requireNonNull(reason);
            Objects.requireNonNull(amount);
            Objects.requireNonNull(currency);
            Objects.requireNonNull(evidenceId);
            Objects.requireNonNull(finding);
            if (orderId <= 0 || stateSince.getNano() % 1000 != 0) {
                throw new IllegalArgumentException("Expected positive order ID and database timestamp precision");
            }
        }
    }

    Result recordReview(UUID trustedOperatorId, Review review);
}
