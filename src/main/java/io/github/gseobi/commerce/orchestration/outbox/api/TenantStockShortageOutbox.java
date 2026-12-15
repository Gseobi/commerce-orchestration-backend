package io.github.gseobi.commerce.orchestration.outbox.api;

public interface TenantStockShortageOutbox {

    void append(TenantStockShortageEvent event);
}
