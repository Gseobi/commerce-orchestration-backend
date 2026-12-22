package io.github.gseobi.commerce.orchestration.order.api;

import java.util.List;

/** Internal read port. Callers must authorize merchant access before invoking it. */
public interface TenantOrderQuery {

    record Summary(String orderId, String status, String totalAmount, String currency) {}

    record Page(List<Summary> items, String next) {}

    /** Merchant-wide newest IDs first. Zero starts the list, otherwise before is exclusive. */
    Page listOrders(long merchantId, long before);

    TenantOrderView getOrder(Long merchantId, Long orderId);
}
