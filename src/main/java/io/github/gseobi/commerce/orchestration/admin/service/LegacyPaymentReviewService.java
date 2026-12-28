package io.github.gseobi.commerce.orchestration.admin.service;

import io.github.gseobi.commerce.orchestration.admin.api.LegacyPaymentReviews;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class LegacyPaymentReviewService implements LegacyPaymentReviews {

    private final JdbcTemplate jdbc;
    private final Duration minimumAge;

    LegacyPaymentReviewService(JdbcTemplate jdbc,
            @Value("${app.payment.legacy-review.minimum-age:PT30M}") Duration minimumAge) {
        if (minimumAge.isNegative() || minimumAge.isZero()) {
            throw new IllegalArgumentException("Review age must be positive");
        }
        this.jdbc = jdbc;
        this.minimumAge = minimumAge;
    }

    @Override
    @Transactional
    public Result recordReview(UUID trustedOperatorId, Review review) {
        Objects.requireNonNull(trustedOperatorId);
        // Lock in a separate statement so the subsequent candidate check sees committed changes.
        var orders = jdbc.queryForList("""
                select id from orders where id = ? and ownership_mode = 'LEGACY' for update
                """, Long.class, review.orderId());
        if (orders.isEmpty()) {
            return Result.NOT_ELIGIBLE;
        }
        int inserted = jdbc.update("""
                insert into legacy_payment_reviews
                    (request_id, order_id, state_since, review_reason, total_amount, currency,
                     operator_id, evidence_id, finding)
                select ?, order_id, state_since, review_reason, total_amount, currency, ?, ?, ?
                from legacy_payment_review_candidates
                where order_id = ? and state_since = ? and state_since < ? and review_reason = ?
                  and total_amount = ? and currency = ?
                on conflict (request_id) do nothing
                """, review.requestId(), trustedOperatorId, review.evidenceId(), review.finding().name(),
                review.orderId(), review.stateSince(), LocalDateTime.now().minus(minimumAge),
                review.reason().name(), review.amount(), review.currency());
        if (inserted == 1) {
            return Result.RECORDED;
        }
        return replayOrReject(trustedOperatorId, review);
    }

    private Result replayOrReject(UUID operator, Review review) {
        var matches = jdbc.queryForList("""
                select order_id = ? and state_since = ? and review_reason = ? and total_amount = ?
                   and currency = ? and operator_id = ? and evidence_id = ? and finding = ?
                from legacy_payment_reviews where request_id = ?
                """, Boolean.class, review.orderId(), review.stateSince(), review.reason().name(),
                review.amount(), review.currency(), operator, review.evidenceId(),
                review.finding().name(), review.requestId());
        if (matches.isEmpty()) {
            return Result.NOT_ELIGIBLE;
        }
        if (!matches.getFirst()) {
            throw new IllegalArgumentException("Review request ID already used");
        }
        return Result.REPLAYED;
    }
}
