package io.github.gseobi.commerce.orchestration.merchant.api;

import static io.github.gseobi.commerce.orchestration.merchant.api.RecoveryDecision.evaluate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.merchant.api.RecoveryDecision.Action;
import io.github.gseobi.commerce.orchestration.merchant.api.RecoveryDecision.Failure;
import io.github.gseobi.commerce.orchestration.merchant.api.RecoveryDecision.Reason;
import io.github.gseobi.commerce.orchestration.merchant.api.RecoveryDecision.Snapshot;
import org.junit.jupiter.api.Test;

class RecoveryDecisionTest {
    private final Snapshot original = new Snapshot(1, 7, 2);
    private final Failure publish = Failure.SETTLEMENT_PUBLISH_FAILED;

    @Test
    void missingOrUnknownPolicyInputsCannotScheduleDelivery() {
        assertThat(evaluate(1, null, publish, 0, true).action()).isEqualTo(Action.MANUAL_REVIEW);
        assertThat(evaluate(1, original, null, 0, true).reason()).isEqualTo(Reason.UNKNOWN_FAILURE);
        assertThat(evaluate(1, original, publish, 0, false).reason()).isEqualTo(Reason.DEDUPLICATION_REQUIRED);
    }

    @Test
    void unrelatedFailuresNeverInheritSettlementRetries() {
        assertThat(evaluate(1, original, Failure.PAYMENT_UNCERTAIN, 0, true).action()).isEqualTo(Action.HOLD);
        assertThat(evaluate(1, original, Failure.WEBHOOK_UNCERTAIN, 0, true).action()).isEqualTo(Action.MANUAL_REVIEW);
        assertThat(evaluate(1, original, Failure.DISPATCH_CANCELLED, 0, true).action()).isEqualTo(Action.MANUAL_REVIEW);
    }

    @Test
    void retryLimitUsesTheSuppliedSnapshot() {
        var newer = new Snapshot(1, 8, 0);
        assertThat(evaluate(1, newer, publish, 0, true).reason()).isEqualTo(Reason.RETRIES_DISABLED);
        var decision = evaluate(1, original, publish, 1, true);
        assertThat(decision.version()).isEqualTo(7);
        assertThat(decision.action()).isEqualTo(Action.RETRY);
        assertThat(evaluate(1, original, publish, 2, true).action()).isEqualTo(Action.DEAD_LETTER);
        assertThat(evaluate(1, original, publish, 3, true).action()).isEqualTo(Action.DEAD_LETTER);
    }

    @Test
    void rejectsForeignPoliciesAndInvalidCounters() {
        assertThatThrownBy(() -> evaluate(2, original, publish, 0, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> evaluate(1, original, publish, -1, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Snapshot(1, 0, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Snapshot(1, 1, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
