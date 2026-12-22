package io.github.gseobi.commerce.orchestration.settlement.api;

import java.util.Map;

/** Tenant orders grouped once per order by latest recorded status. */
public interface SettlementStatusCounts {
    Map<String, Long> count(long merchantId);
}
