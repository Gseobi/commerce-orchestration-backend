package io.github.gseobi.commerce.orchestration.outbox.api;

public record TenantSettlementEvent(long merchantId, long orderId) {

    public static final String TOPIC = "commerce.tenant.settlement.requested";

    public TenantSettlementEvent {
        if (merchantId <= 0 || orderId <= 0) {
            throw new IllegalArgumentException("Positive merchant and order identifiers are required");
        }
    }
}
