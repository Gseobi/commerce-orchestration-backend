package io.github.gseobi.commerce.orchestration.shipping.api;

import java.util.Objects;

/** Worker-only inquiry after a lost response. No allocation, dispatch or cancellation. */
public final class CarrierRecovery {
    private CarrierRecovery() {}

    public static CarrierPort.RegistrationResult reconcile(CarrierPort carrier, CarrierPort.Registration original) {
        Objects.requireNonNull(original);
        var result = carrier.lookupRegistration(original);
        if (result == null || (result.booking() != null && !original.scope().equals(result.booking().scope()))) {
            return new CarrierPort.RegistrationResult(CarrierPort.Outcome.UNKNOWN, null);
        }
        return result;
    }
}
