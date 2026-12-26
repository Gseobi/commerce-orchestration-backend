package io.github.gseobi.commerce.orchestration.shipping.service;

import java.security.GeneralSecurityException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class SyntheticAddressKeys implements AddressCipher.Keys {
    private record Key(AddressCipher.Scope scope, UUID reference) {}
    private final ConcurrentHashMap<Key, SecretKey> keys = new ConcurrentHashMap<>();

    private final ThreadLocal<Runnable> nextResolution = new ThreadLocal<>();

    public void onNextResolution(Runnable event) {
        nextResolution.set(event);
    }

    @Override
    public UUID allocate(AddressCipher.Scope scope) throws GeneralSecurityException {
        requireNoTransaction();
        var ref = UUID.randomUUID();
        keys.put(new Key(scope, ref), KeyGenerator.getInstance("AES").generateKey());
        return ref;
    }

    @Override
    public SecretKey resolve(AddressCipher.Scope scope, UUID reference) throws GeneralSecurityException {
        requireNoTransaction();
        var key = keys.get(new Key(scope, reference));
        if (key == null) {
            throw new GeneralSecurityException("Missing test key");
        }
        Runnable event = nextResolution.get();
        nextResolution.remove();
        if (event != null) {
            event.run();
        }
        return key;
    }

    @Override
    public void discardUnused(AddressCipher.Scope scope, UUID reference) {
        requireNoTransaction();
        keys.remove(new Key(scope, reference));
    }

    public int retainedCount() {
        return keys.size();
    }

    private void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new AssertionError("Key operation inside transaction");
        }
    }
}
