package io.github.gseobi.commerce.orchestration.shipping.service;

import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentAddresses.RetentionResult;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** One bounded sweep of provider-owned metadata. A missing DB row alone never proves rollback. */
final class AddressKeyRetention {
    private static final int LIMIT = 32;

    enum State { ACTIVE, EXPIRED, CONFIRMED_UNUSED }

    record Candidate(UUID reference, State state) {
        Candidate {
            Objects.requireNonNull(reference);
            Objects.requireNonNull(state);
        }

        @Override public String toString() { return "Candidate[redacted]"; }
    }

    interface Inventory extends AddressCipher.Keys {
        // CONFIRMED_UNUSED needs independent proof of a failed allocation or known rollback.
        // Never infer failure from age or a missing DB row.
        // Fair rotation across calls, including failed disposals. Never reuse a reference.
        List<Candidate> inventory(AddressCipher.Scope scope, int limit) throws GeneralSecurityException;

        // Atomically revalidate scope, state and expiry or confirmed failed allocation.
        // Audit destruction with actor, retain a tombstone outside shipment DB backups,
        // and return false if already gone. A failed attempt must remain discoverable.
        boolean destroyIfEligible(AddressCipher.Scope scope, Candidate candidate, String actor)
                throws GeneralSecurityException;
    }

    static RetentionResult reconcile(Inventory provider, AddressCipher.Scope scope, String actor,
            Supplier<Optional<UUID>> authorizedReference) throws GeneralSecurityException {
        var candidates = List.copyOf(provider.inventory(scope, LIMIT));
        if (candidates.size() > LIMIT) {
            throw new GeneralSecurityException("Address key inventory exceeds limit");
        }
        var stored = Objects.requireNonNull(authorizedReference.get());
        int destroyed = 0;
        int held = 0;
        for (var candidate : candidates) {
            boolean linked = stored.filter(candidate.reference()::equals).isPresent();
            if (candidate.state() == State.ACTIVE) {
                if (!linked) {
                    held++;
                }
            } else if (candidate.state() == State.CONFIRMED_UNUSED && linked) {
                held++;
            } else if (provider.destroyIfEligible(scope, candidate, actor)) {
                destroyed++;
            }
        }
        return new RetentionResult(candidates.size(), destroyed, held);
    }
}
