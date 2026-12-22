package io.github.gseobi.commerce.orchestration.payment.api;

import java.util.Map;

/** Tenant orders grouped once per order by latest recorded status. */
public interface PaymentStatusCounts {
    Map<String, Long> count(long merchantId);
}
