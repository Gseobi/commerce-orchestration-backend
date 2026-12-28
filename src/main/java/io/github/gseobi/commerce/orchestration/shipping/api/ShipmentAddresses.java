package io.github.gseobi.commerce.orchestration.shipping.api;

import java.security.GeneralSecurityException;

/** Internal workflow only. Supply the authenticated actor, never an HTTP request field. */
public interface ShipmentAddresses {
    record Snapshot(long merchantId, long orderId, long shipmentId, long version) {
        public Snapshot {
            if (merchantId <= 0 || orderId <= 0 || shipmentId <= 0 || version <= 0) {
                throw new IllegalArgumentException("Invalid shipment address scope");
            }
        }
    }

    void store(Snapshot snapshot, String trustedActor, byte[] address) throws GeneralSecurityException;

    /** Rotate the wrapping key without changing the address version or extending retention. */
    void rotateWrappingKey(Snapshot snapshot, String trustedActor) throws GeneralSecurityException;

    record RetentionResult(int inspected, int destroyed, int heldForReview) {}

    /** Review one provider batch, including keys of cancelled shipments. */
    RetentionResult reconcileKeys(Snapshot snapshot, String trustedActor) throws GeneralSecurityException;

    /** Caller must discard and clear plaintext after use. */
    byte[] open(Snapshot snapshot, String trustedActor) throws GeneralSecurityException;
}
