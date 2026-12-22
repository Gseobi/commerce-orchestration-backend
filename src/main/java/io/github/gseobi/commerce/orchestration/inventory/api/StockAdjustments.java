package io.github.gseobi.commerce.orchestration.inventory.api;

import java.time.Instant;
import java.util.List;

public interface StockAdjustments {
    record Scope(long merchant, long store, long sku) {}
    enum Kind { IN, OUT, COUNT }
    record Change(String reference, Kind kind, long quantity, long expected) {}
    record Entry(String id, String reference, Kind kind, String quantity, String previous,
                 String resulting, Instant createdAt) {}

    void apply(Scope scope, String actor, Change change);
    List<Entry> history(Scope scope, long before);
}
