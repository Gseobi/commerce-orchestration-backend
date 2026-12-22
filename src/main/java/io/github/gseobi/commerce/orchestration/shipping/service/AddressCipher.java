package io.github.gseobi.commerce.orchestration.shipping.service;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** No default provider. Resolve keys from authenticated shipment context, never from request data. */
final class AddressCipher {
    private static final int MAX_ADDRESS_BYTES = 4096;

    interface Keys {
        // Allocate a fresh per-snapshot AES key and retain only its wrapped form outside this process.
        UUID allocate(Scope scope) throws GeneralSecurityException;
        // Idempotent. Only discard a fresh allocation owned by this scope and attempt.
        void discardUnused(Scope scope, UUID reference) throws GeneralSecurityException;
        SecretKey resolve(Scope scope, UUID reference) throws GeneralSecurityException;
    }

    record Scope(long merchantId, long shipmentId, long addressVersion) {
        Scope {
            if (merchantId <= 0 || shipmentId <= 0 || addressVersion <= 0) {
                throw new IllegalArgumentException("Invalid address scope");
            }
        }

        byte[] aad(UUID keyRef) {
            return ByteBuffer.allocate(41).put((byte) 1).putLong(merchantId).putLong(shipmentId)
                    .putLong(addressVersion).putLong(keyRef.getMostSignificantBits())
                    .putLong(keyRef.getLeastSignificantBits()).array();
        }
    }

    record Envelope(UUID keyRef, byte[] nonce, byte[] ciphertext) {
        Envelope {
            Objects.requireNonNull(keyRef);
            if (nonce.length != 12 || ciphertext.length <= 16 || ciphertext.length > MAX_ADDRESS_BYTES + 16) {
                throw new IllegalArgumentException("Invalid encrypted address");
            }
            nonce = nonce.clone();
            ciphertext = ciphertext.clone();
        }

        @Override public byte[] nonce() { return nonce.clone(); }
        @Override public byte[] ciphertext() { return ciphertext.clone(); }
        @Override public String toString() { return "AddressEnvelope[redacted]"; }
    }

    private final Keys keys;
    private final SecureRandom random = new SecureRandom();

    AddressCipher(Keys keys) {
        this.keys = Objects.requireNonNull(keys);
    }

    Envelope seal(Scope scope, byte[] address) throws GeneralSecurityException {
        Objects.requireNonNull(scope);
        if (address.length == 0 || address.length > MAX_ADDRESS_BYTES) {
            throw new IllegalArgumentException("Invalid address size");
        }
        UUID key = keys.allocate(scope);
        try {
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            return new Envelope(key, nonce, cipher(Cipher.ENCRYPT_MODE, scope, key, nonce).doFinal(address));
        } catch (GeneralSecurityException | RuntimeException failure) {
            discardUnused(scope, key, failure);
            throw failure;
        }
    }

    void discardUnused(Scope scope, UUID reference, Exception failure) {
        try {
            keys.discardUnused(scope, reference);
        } catch (GeneralSecurityException | RuntimeException cleanup) {
            if (failure != cleanup) {
                failure.addSuppressed(cleanup);
            }
        }
    }

    byte[] open(Scope scope, Envelope envelope) throws GeneralSecurityException {
        return cipher(Cipher.DECRYPT_MODE, scope, envelope.keyRef(), envelope.nonce()).doFinal(envelope.ciphertext());
    }

    private Cipher cipher(int mode, Scope scope, UUID key, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, keys.resolve(scope, key), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(scope.aad(key));
        return cipher;
    }
}
