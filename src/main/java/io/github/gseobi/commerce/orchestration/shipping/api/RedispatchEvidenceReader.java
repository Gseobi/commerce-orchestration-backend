package io.github.gseobi.commerce.orchestration.shipping.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Trusted, read-only adapter. Resolve the original payment and carrier account from the
 * supplied scope. Never accept caller assertions or infer a negative from a missing record.
 * Report UNKNOWN on inconclusive or partial reads. Never resubmit a payment or booking.
 */
public interface RedispatchEvidenceReader {
    record Inquiry(long merchantId, long orderId, long shipmentId, UUID challenge) {}

    enum Payment { APPROVED_UNREFUNDED, REFUNDED_OR_REVERSED, UNKNOWN }

    enum Carrier { NOT_ACCEPTED, ACCEPTED, UNKNOWN }

    /** The earlier of the two authoritative expiry times bounds this snapshot. */
    record Snapshot(Inquiry binding, Payment payment, Carrier carrier, Instant validUntil) {}

    Snapshot read(Inquiry inquiry);
}
