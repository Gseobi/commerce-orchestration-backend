package io.github.gseobi.commerce.orchestration.shipping.api;

import java.util.UUID;

public interface ShipmentPreparation {
    record Prepared(long shipmentId, long parcelId) {}

    /** Internal only. The identity must come from the trusted authentication boundary. */
    Prepared prepare(long merchantId, String trustedActor, long orderId, UUID requestId);
}
