package io.github.gseobi.commerce.orchestration.outbox.api;

public interface TenantSettlementOutbox {

    void append(TenantSettlementEvent event);
}
