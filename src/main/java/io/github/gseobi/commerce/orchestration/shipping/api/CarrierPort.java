package io.github.gseobi.commerce.orchestration.shipping.api;

import java.util.Objects;
import java.util.UUID;

/** Worker-only adapter contract. References are opaque internal IDs, never addresses or credentials. */
public interface CarrierPort {
    record Scope(long merchantId, long shipmentId, long parcelId, UUID accountRef) {
        public Scope {
            if (merchantId <= 0 || shipmentId <= 0 || parcelId <= 0) {
                throw new IllegalArgumentException("Invalid shipment scope");
            }
            Objects.requireNonNull(accountRef);
        }
    }

    record Registration(Scope scope, UUID requestId, long addressVersion) {
        public Registration {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(requestId);
            if (addressVersion <= 0) {
                throw new IllegalArgumentException("Invalid address version");
            }
        }
    }

    record Booking(Scope scope, UUID bookingRef) {
        public Booking {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(bookingRef);
        }
    }

    record Cancellation(Booking booking, UUID requestId) {
        public Cancellation {
            Objects.requireNonNull(booking);
            Objects.requireNonNull(requestId);
        }
    }

    enum Outcome { CONFIRMED, REJECTED, UNKNOWN }
    enum Status { REGISTERED, IN_TRANSIT, DELIVERED, CANCELLED, UNKNOWN }

    record RegistrationResult(Outcome outcome, Booking booking) {
        public RegistrationResult {
            Objects.requireNonNull(outcome);
            if ((outcome == Outcome.CONFIRMED) != (booking != null)) {
                throw new IllegalArgumentException("Only a confirmed registration has a booking");
            }
        }
    }

    RegistrationResult register(Registration command);
    /** Read only. Adapters without request-key lookup must never fall back to register(). */
    default RegistrationResult lookupRegistration(Registration original) {
        return new RegistrationResult(Outcome.UNKNOWN, null);
    }

    Outcome cancel(Cancellation command);
    Status queryStatus(Booking booking);
}
