package io.github.gseobi.commerce.orchestration.orchestration.financial;

/** Authorized merchant reads only. Missing local records have null status, never a provider inference. */
public interface TenantFinancialStatus {
    record Snapshot(String orderId, String orderStatus, String paymentStatus, String settlementStatus) {}

    Snapshot get(long merchantId, long orderId);
}
