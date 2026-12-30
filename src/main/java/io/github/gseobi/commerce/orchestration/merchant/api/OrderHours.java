package io.github.gseobi.commerce.orchestration.merchant.api;

import java.time.Instant;

public interface OrderHours {
    boolean configured(long merchantId);
    /** For newly inserted orders only, using the store time zone and persisted creation time. */
    void requireOpen(long merchantId, String timezone, Instant at);
}
