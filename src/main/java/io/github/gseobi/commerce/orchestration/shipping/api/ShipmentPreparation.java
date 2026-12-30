package io.github.gseobi.commerce.orchestration.shipping.api;

import java.util.Optional;
import java.util.UUID;

public interface ShipmentPreparation {
    record Prepared(long shipmentId, long parcelId) {}

    /** Internal only. The identity must come from the trusted authentication boundary. */
    Prepared prepare(long merchantId, String trustedActor, long orderId, UUID requestId);

    enum RedispatchCheck { BLOCKED, EXTERNAL_VERIFICATION_REQUIRED }

    /** Local checks only. Neither outcome authorizes dispatch. */
    RedispatchCheck checkRedispatch(long merchantId, String trustedActor, long orderId, long shipmentId);

    enum Status { PREPARED, CANCELLED, IN_TRANSIT, DELIVERED }

    /** Internal operator confirmation only. A duplicate of the current milestone is a no-op. */
    boolean advance(long merchantId, String trustedActor, long orderId, long shipmentId, Status target);

    Optional<Status> status(long merchantId, String trustedActor, long shipmentId);

    /** Repeating the successful cancellation key returns true without changing the original actor. */
    boolean cancel(long merchantId, String trustedActor, long shipmentId, UUID cancellationId);
}
