package io.github.gseobi.commerce.orchestration.shipping.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import io.github.gseobi.commerce.orchestration.shipping.api.CarrierPort;
import io.github.gseobi.commerce.orchestration.shipping.api.CarrierRecovery;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CarrierRecoveryTest {
    private final CarrierPort.Scope scope = new CarrierPort.Scope(1, 2, 3, UUID.randomUUID());
    private final CarrierPort.Registration command = new CarrierPort.Registration(scope, UUID.randomUUID(), 1);

    @Test
    void lostResponseIsReconciledByOriginalRequestWithoutRebooking() {
        var carrier = new SyntheticCarrier();
        assertThat(carrier.register(command).outcome()).isEqualTo(CarrierPort.Outcome.UNKNOWN);
        var booking = CarrierRecovery.reconcile(carrier, command).booking();
        assertThat(booking.scope()).isEqualTo(scope);
        assertThat(CarrierRecovery.reconcile(carrier, command).booking()).isEqualTo(booking);
        for (var other : java.util.List.of(new CarrierPort.Registration(scope, command.requestId(), 2),
                new CarrierPort.Registration(scope, UUID.randomUUID(), 1))) {
            assertThat(CarrierRecovery.reconcile(carrier, other).outcome()).isEqualTo(CarrierPort.Outcome.UNKNOWN);
        }
        var cancel = new CarrierPort.Cancellation(booking, UUID.randomUUID());
        assertThat(carrier.cancel(cancel)).isEqualTo(CarrierPort.Outcome.CONFIRMED);
        assertThat(carrier.queryStatus(booking)).isEqualTo(CarrierPort.Status.CANCELLED);
        assertThat(carrier.registrations).isOne();
    }

    @Test
    void foreignOrMissingBookingDoesNotBecomeProofOfRegistration() {
        var carrier = mock(CarrierPort.class);
        var foreign = new CarrierPort.Scope(99, 2, 3, scope.accountRef());
        when(carrier.lookupRegistration(command))
                .thenReturn(new CarrierPort.RegistrationResult(CarrierPort.Outcome.CONFIRMED,
                        new CarrierPort.Booking(foreign, UUID.randomUUID())))
                .thenReturn(null);
        for (int i = 0; i < 2; i++) {
            var result = CarrierRecovery.reconcile(carrier, command);
            assertThat(result.outcome()).isEqualTo(CarrierPort.Outcome.UNKNOWN);
            assertThat(result.booking()).isNull();
        }
        verify(carrier, org.mockito.Mockito.times(2)).lookupRegistration(command);
        verifyNoMoreInteractions(carrier);
    }

    private static final class SyntheticCarrier implements CarrierPort {
        private Registration original;
        private Booking booking;
        private Status status = Status.UNKNOWN;
        private int registrations;

        public RegistrationResult register(Registration command) {
            registrations++;
            original = command;
            booking = new Booking(command.scope(), UUID.randomUUID());
            status = Status.REGISTERED;
            return new RegistrationResult(Outcome.UNKNOWN, null);
        }

        public RegistrationResult lookupRegistration(Registration request) {
            return request.equals(original) ? new RegistrationResult(Outcome.CONFIRMED, booking)
                    : new RegistrationResult(Outcome.UNKNOWN, null);
        }

        public Outcome cancel(Cancellation command) {
            if (!command.booking().equals(booking)) {
                return Outcome.REJECTED;
            }
            status = Status.CANCELLED;
            return Outcome.CONFIRMED;
        }

        public Status queryStatus(Booking request) {
            return request.equals(booking) ? status : Status.UNKNOWN;
        }
    }
}
