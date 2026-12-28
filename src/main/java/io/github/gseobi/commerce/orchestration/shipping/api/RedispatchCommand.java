package io.github.gseobi.commerce.orchestration.shipping.api;

import java.util.UUID;

/** Internal operator command. The caller supplies an authenticated subject and a non-PII reason. */
public interface RedispatchCommand {
    ShipmentPreparation.Prepared redispatch(long merchantId, String trustedActor, long orderId,
            long cancelledShipmentId, UUID requestId, String reason);
}
