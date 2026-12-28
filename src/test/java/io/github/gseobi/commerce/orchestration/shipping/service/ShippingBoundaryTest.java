package io.github.gseobi.commerce.orchestration.shipping.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.shipping.api.CarrierPort;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.AEADBadTagException;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;

class ShippingBoundaryTest {
    @Test
    void scopeAndCiphertextAreAuthenticatedEvenWhenTheProviderReturnsTheSameKey() throws Exception {
        var known = new HashMap<UUID, SecretKey>();
        var cipher = new AddressCipher(new AddressCipher.Keys() {
            public UUID allocate(AddressCipher.Scope scope) throws GeneralSecurityException {
                var ref = UUID.randomUUID();
                var generator = KeyGenerator.getInstance("AES");
                generator.init(256);
                known.put(ref, generator.generateKey());
                return ref;
            }

            public void discardUnused(AddressCipher.Scope scope, UUID reference) {
                known.remove(reference);
            }

            public void rewrap(AddressCipher.Scope scope, UUID reference, String actor) {
                throw new UnsupportedOperationException();
            }

            public AddressCipher.ResolvedKey resolve(AddressCipher.Scope scope, UUID reference) throws GeneralSecurityException {
                if (!known.containsKey(reference)) {
                    throw new GeneralSecurityException("Unavailable key");
                }
                return new AddressCipher.ResolvedKey(known.get(reference), java.time.Instant.MAX);
            }
        });
        var scope = new AddressCipher.Scope(1, 2, 3);
        assertThatThrownBy(() -> cipher.seal(scope, new byte[4097])).isInstanceOf(IllegalArgumentException.class);
        assertThat(known).isEmpty();
        assertThat(cipher.seal(scope, new byte[4096]).ciphertext()).hasSize(4112);
        byte[] data = "synthetic-only".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var first = cipher.seal(scope, data);
        var next = cipher.seal(new AddressCipher.Scope(1, 2, 4), data);
        assertThat(first.keyRef()).isNotEqualTo(next.keyRef());
        assertThat(first.toString()).isEqualTo("AddressEnvelope[redacted]");
        for (var other : java.util.List.of(new AddressCipher.Scope(2, 2, 3),
                new AddressCipher.Scope(1, 3, 3), new AddressCipher.Scope(1, 2, 4))) {
            assertThatThrownBy(() -> cipher.open(other, first)).isInstanceOf(AEADBadTagException.class);
        }
        var bytes = first.ciphertext();
        bytes[0] ^= 1;
        var altered = new AddressCipher.Envelope(first.keyRef(), first.nonce(), bytes);
        assertThatThrownBy(() -> cipher.open(scope, altered)).isInstanceOf(AEADBadTagException.class);
        assertThat(cipher.open(scope, first)).isEqualTo(data);
        known.remove(first.keyRef());
        assertThatThrownBy(() -> cipher.open(scope, first)).isInstanceOf(GeneralSecurityException.class);
    }

    @Test
    void rejectsExpiredProviderResponseEvenIfItIncludesTheCorrectKey() throws Exception {
        var keys = org.mockito.Mockito.mock(AddressCipher.Keys.class);
        var scope = new AddressCipher.Scope(1, 2, 3);
        var ref = UUID.randomUUID();
        var key = KeyGenerator.getInstance("AES").generateKey();
        org.mockito.Mockito.when(keys.allocate(scope)).thenReturn(ref);
        org.mockito.Mockito.when(keys.resolve(scope, ref))
                .thenReturn(new AddressCipher.ResolvedKey(key, java.time.Instant.MAX))
                .thenReturn(new AddressCipher.ResolvedKey(key, java.time.Instant.EPOCH));
        var cipher = new AddressCipher(keys);
        var envelope = cipher.seal(scope, new byte[]{1});
        assertThatThrownBy(() -> cipher.open(scope, envelope)).isInstanceOf(GeneralSecurityException.class);
    }

    @Test
    void encryptionFailureDiscardsAllocationAndKeepsOriginalException() throws Exception {
        var keys = org.mockito.Mockito.mock(AddressCipher.Keys.class);
        var scope = new AddressCipher.Scope(1, 2, 3);
        var ref = UUID.randomUUID();
        var failure = new GeneralSecurityException("resolve");
        var cleanup = new GeneralSecurityException("discard");
        org.mockito.Mockito.when(keys.allocate(scope)).thenReturn(ref);
        org.mockito.Mockito.when(keys.resolve(scope, ref)).thenThrow(failure);
        org.mockito.Mockito.doThrow(cleanup).when(keys).discardUnused(scope, ref);
        assertThatThrownBy(() -> new AddressCipher(keys).seal(scope, new byte[1])).isSameAs(failure);
        assertThat(failure.getSuppressed()).containsExactly(cleanup);
        org.mockito.Mockito.verify(keys).discardUnused(scope, ref);
    }

    @Test
    void expiredKeysCannotOpenRestoredSnapshotsAndDisposalCanBeRetried() throws Exception {
        var keys = new SyntheticAddressKeys();
        var cipher = new AddressCipher(keys);
        var scope = new AddressCipher.Scope(1, 2, 3);
        var envelope = cipher.seal(scope, new byte[] {1});
        keys.expire(envelope.keyRef());
        var candidate = keys.inventory(scope, 1).getFirst();
        assertThatThrownBy(() -> keys.destroyIfEligible(new AddressCipher.Scope(2, 2, 3), candidate, "owner"))
                .isInstanceOf(GeneralSecurityException.class);
        assertThatThrownBy(() -> AddressKeyRetention.reconcile(keys, scope, "owner", () -> {
            throw new IllegalStateException("access revoked");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(keys.retainedCount()).isOne();
        var result = AddressKeyRetention.reconcile(keys, scope, "owner", () -> Optional.of(envelope.keyRef()));
        assertThat(result.destroyed()).isOne();
        assertThat(keys.destroyIfEligible(scope, candidate, "owner")).isFalse();
        assertThat(keys.retainedCount()).isZero();
        assertThatThrownBy(() -> cipher.open(scope, envelope)).isInstanceOf(GeneralSecurityException.class);
    }

    @Test
    void onlyConfirmedUnlinkedAllocationsAreDiscardedAndFailuresRemainRetryable() throws Exception {
        var keys = org.mockito.Mockito.spy(new SyntheticAddressKeys());
        var scope = new AddressCipher.Scope(1, 2, 3);
        var stored = keys.allocate(scope);
        var unused = keys.allocate(scope);
        var ambiguous = keys.allocate(scope);
        keys.markFailedDiscard(scope, stored);
        keys.markFailedDiscard(scope, unused);
        var candidate = new AddressKeyRetention.Candidate(unused, AddressKeyRetention.State.CONFIRMED_UNUSED);
        org.mockito.Mockito.doThrow(new GeneralSecurityException("provider unavailable")).doCallRealMethod()
                .when(keys).destroyIfEligible(scope, candidate, "owner");
        assertThatThrownBy(() -> AddressKeyRetention.reconcile(keys, scope, "owner", () -> Optional.of(stored)))
                .isInstanceOf(GeneralSecurityException.class);
        assertThat(keys.retainedCount()).isEqualTo(3);
        var retry = AddressKeyRetention.reconcile(keys, scope, "owner", () -> Optional.of(stored));
        assertThat(retry.inspected()).isEqualTo(3);
        assertThat(retry.destroyed()).isOne();
        assertThat(retry.heldForReview()).isEqualTo(2);
        assertThat(keys.resolve(scope, stored)).isNotNull();
        assertThat(keys.resolve(scope, ambiguous)).isNotNull();
        assertThatThrownBy(() -> keys.resolve(scope, unused)).isInstanceOf(GeneralSecurityException.class);
    }

    @Test
    void unresolvedAllocationsCannotStarveLaterExpiredKeys() throws Exception {
        var keys = new SyntheticAddressKeys();
        var scope = new AddressCipher.Scope(1, 2, 3);
        for (int i = 0; i < 32; i++) {
            keys.allocate(scope);
        }
        keys.expire(keys.allocate(scope));
        var first = AddressKeyRetention.reconcile(keys, scope, "owner", Optional::empty);
        assertThat(first.heldForReview()).isEqualTo(32);
        assertThat(first.destroyed()).isZero();
        var next = AddressKeyRetention.reconcile(keys, scope, "owner", Optional::empty);
        assertThat(next.destroyed()).isOne();
        assertThat(keys.retainedCount()).isEqualTo(32);
    }

    @Test
    void anUnconfirmedBookingCannotBeUsedForTracking() {
        var scope = new CarrierPort.Scope(1, 2, 3, UUID.randomUUID());
        var booking = new CarrierPort.Booking(scope, UUID.randomUUID());
        assertThatThrownBy(() -> new CarrierPort.RegistrationResult(CarrierPort.Outcome.UNKNOWN, booking))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CarrierPort.RegistrationResult(CarrierPort.Outcome.CONFIRMED, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CarrierPort.Registration(scope, UUID.randomUUID(), 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
