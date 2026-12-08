package io.github.gseobi.commerce.orchestration.order.api;

import java.util.UUID;

/** Internal only. The caller must authorize WRITE access for the merchant before invoking this port. */
public interface TenantOrderCommands {

    TenantOrderView create(Long merchantId, CreateTenantOrderCommand command);

    /** Same merchant, request ID and input return the existing order in its current state. */
    TenantOrderView createIdempotently(Long merchantId, UUID requestId, CreateTenantOrderCommand command);

    /** Derives totals from locked catalog offers; shares the creation request namespace with header orders. */
    TenantLineOrderView createLineOrder(Long merchantId, UUID requestId, CreateTenantLineOrderCommand command);

    TenantOrderView cancelCreated(Long merchantId, Long orderId);
}
