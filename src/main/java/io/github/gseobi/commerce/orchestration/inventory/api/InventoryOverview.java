package io.github.gseobi.commerce.orchestration.inventory.api;

public interface InventoryOverview {
    record Totals(String reservedUnits, long shortageCount) {}
    Totals current(long merchantId);
}
