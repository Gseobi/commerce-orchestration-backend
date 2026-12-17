package io.github.gseobi.commerce.orchestration.merchant.api;

/** Side-effect-free recommendation for an authorized order and its original policy. */
public record RecoveryDecision(long merchantId, long version, Failure failure, int retriesUsed,
                               Action action, Reason reason) {
    public enum Failure {
        PAYMENT_UNCERTAIN, SETTLEMENT_PUBLISH_FAILED, WEBHOOK_UNCERTAIN, DISPATCH_CANCELLED, UNKNOWN
    }

    public enum Action { HOLD, MANUAL_REVIEW, RETRY, DEAD_LETTER }

    public enum Reason {
        POLICY_MISSING, PAYMENT_EVIDENCE_REQUIRED, DELIVERY_UNCERTAIN, DISPATCH_REVIEW,
        UNKNOWN_FAILURE, DEDUPLICATION_REQUIRED, RETRIES_DISABLED, LIMIT_REACHED, RETRY_ALLOWED
    }

    public record Snapshot(long merchantId, long version, int maxSettlementRetries) {
        public Snapshot {
            if (merchantId <= 0 || version <= 0 || maxSettlementRetries < 0) {
                throw new IllegalArgumentException("Invalid recovery policy");
            }
        }
    }

    public static RecoveryDecision evaluate(long merchantId, Snapshot policy, Failure failure,
                                            int retriesUsed, boolean replaySafe) {
        if (merchantId <= 0 || retriesUsed < 0 || (policy != null && policy.merchantId() != merchantId)) {
            throw new IllegalArgumentException("Invalid recovery context");
        }
        Failure category = failure == null ? Failure.UNKNOWN : failure;
        if (policy == null) {
            return new RecoveryDecision(merchantId, 0, category, retriesUsed, Action.MANUAL_REVIEW,
                    Reason.POLICY_MISSING);
        }
        Reason reason = switch (category) {
            case PAYMENT_UNCERTAIN -> Reason.PAYMENT_EVIDENCE_REQUIRED;
            case WEBHOOK_UNCERTAIN -> Reason.DELIVERY_UNCERTAIN;
            case DISPATCH_CANCELLED -> Reason.DISPATCH_REVIEW;
            case UNKNOWN -> Reason.UNKNOWN_FAILURE;
            case SETTLEMENT_PUBLISH_FAILED -> {
                if (!replaySafe) {
                    yield Reason.DEDUPLICATION_REQUIRED;
                }
                if (policy.maxSettlementRetries() == 0) {
                    yield Reason.RETRIES_DISABLED;
                }
                yield retriesUsed >= policy.maxSettlementRetries() ? Reason.LIMIT_REACHED : Reason.RETRY_ALLOWED;
            }
        };
        Action action = switch (reason) {
            case PAYMENT_EVIDENCE_REQUIRED -> Action.HOLD;
            case RETRY_ALLOWED -> Action.RETRY;
            case LIMIT_REACHED -> Action.DEAD_LETTER;
            default -> Action.MANUAL_REVIEW;
        };
        return new RecoveryDecision(merchantId, policy.version(), category, retriesUsed, action, reason);
    }
}
