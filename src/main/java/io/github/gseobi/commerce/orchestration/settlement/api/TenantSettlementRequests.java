package io.github.gseobi.commerce.orchestration.settlement.api;

public interface TenantSettlementRequests {

    void request(long merchantId, long orderId);
}
