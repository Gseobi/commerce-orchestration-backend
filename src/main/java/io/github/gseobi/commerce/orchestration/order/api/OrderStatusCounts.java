package io.github.gseobi.commerce.orchestration.order.api;

import java.util.Map;

/** Tenant orders grouped once per order by current status. */
public interface OrderStatusCounts {
    Map<String, Long> count(long merchantId);
}
