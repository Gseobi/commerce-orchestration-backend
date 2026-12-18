package io.github.gseobi.commerce.orchestration.order.api;

import io.github.gseobi.commerce.orchestration.merchant.api.RecoveryDecision;

/** Policy management supports OIDC. Assessment stays internal. Use a verified identity and trusted delivery evidence. No dispatch side effects. */
public interface OrderRecovery {
    record Policy(long version, int maxSettlementRetries) {}

    java.util.Optional<Policy> current(long merchantId, String trustedActor);

    boolean publish(long merchantId, String trustedActor, long expectedVersion, int maxRetries);

    RecoveryDecision assess(long merchantId, String trustedActor, long orderId,
            RecoveryDecision.Failure failure, int retriesUsed, boolean replaySafe);
}
