package io.github.gseobi.commerce.orchestration.shipping.service;

import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class SyntheticAddressKeys implements AddressKeyRetention.Inventory {
    private record Key(AddressCipher.Scope scope, UUID reference) {}
    private record Wrapped(SecretKey wrappingKey, byte[] bytes, Instant expiresAt, String rotatedBy) {
        AddressCipher.ResolvedKey unwrap() throws GeneralSecurityException {
            Cipher cipher = Cipher.getInstance("AESWrap");
            cipher.init(Cipher.UNWRAP_MODE, wrappingKey);
            return new AddressCipher.ResolvedKey(
                    (SecretKey) cipher.unwrap(bytes, "AES", Cipher.SECRET_KEY), expiresAt);
        }
    }

    private final LinkedHashMap<Key, Wrapped> keys = new LinkedHashMap<>(16, .75f, true);
    private final HashMap<Key, String> destroyedBy = new HashMap<>();
    private final java.util.Set<Key> confirmedUnused = new java.util.HashSet<>();
    private final ThreadLocal<Runnable> nextResolution = new ThreadLocal<>();
    private SecretKey current;

    public void onNextResolution(Runnable event) {
        nextResolution.set(event);
    }

    public synchronized void advanceWrappingKey() throws GeneralSecurityException {
        current = KeyGenerator.getInstance("AES").generateKey();
    }

    private Wrapped wrap(SecretKey key, Instant expiresAt, String actor) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AESWrap");
        cipher.init(Cipher.WRAP_MODE, current);
        return new Wrapped(current, cipher.wrap(key), expiresAt, actor);
    }

    @Override
    public synchronized UUID allocate(AddressCipher.Scope scope) throws GeneralSecurityException {
        requireNoTransaction();
        if (current == null) {
            advanceWrappingKey();
        }
        var ref = UUID.randomUUID();
        keys.put(new Key(scope, ref), wrap(KeyGenerator.getInstance("AES").generateKey(),
                Instant.now().plusSeconds(3600), null));
        return ref;
    }

    private synchronized Wrapped lookup(Key key) throws GeneralSecurityException {
        requireNoTransaction();
        var wrapped = keys.get(key);
        if (wrapped == null || !Instant.now().isBefore(wrapped.expiresAt())) {
            throw new GeneralSecurityException("Missing or expired test key");
        }
        return wrapped;
    }

    @Override
    public AddressCipher.ResolvedKey resolve(AddressCipher.Scope scope, UUID reference)
            throws GeneralSecurityException {
        var key = lookup(new Key(scope, reference)).unwrap();
        Runnable event = nextResolution.get();
        nextResolution.remove();
        if (event != null) {
            event.run();
        }
        return key;
    }

    @Override
    public synchronized void rewrap(AddressCipher.Scope scope, UUID reference, String actor)
            throws GeneralSecurityException {
        var key = new Key(scope, reference);
        var previous = lookup(key);
        if (!previous.wrappingKey().equals(current)) {
            keys.put(key, wrap(previous.unwrap().key(), previous.expiresAt(), actor));
        }
    }

    public synchronized String rotatedBy(UUID reference) {
        return keys.entrySet().stream().filter(e -> e.getKey().reference().equals(reference))
                .findFirst().orElseThrow().getValue().rotatedBy();
    }

    public synchronized void expire(UUID reference) {
        keys.replaceAll((key, value) -> key.reference().equals(reference)
                ? new Wrapped(value.wrappingKey(), value.bytes(), Instant.EPOCH, value.rotatedBy()) : value);
    }

    @Override
    public synchronized void discardUnused(AddressCipher.Scope scope, UUID reference) {
        requireNoTransaction();
        keys.remove(new Key(scope, reference));
    }

    synchronized void markFailedDiscard(AddressCipher.Scope scope, UUID ref) {
        confirmedUnused.add(new Key(scope, ref));
    }

    private AddressKeyRetention.State state(Key key, Wrapped wrapped) {
        if (!Instant.now().isBefore(wrapped.expiresAt())) {
            return AddressKeyRetention.State.EXPIRED;
        }
        return confirmedUnused.contains(key)
                ? AddressKeyRetention.State.CONFIRMED_UNUSED : AddressKeyRetention.State.ACTIVE;
    }

    @Override
    public synchronized List<AddressKeyRetention.Candidate> inventory(AddressCipher.Scope scope, int limit) {
        requireNoTransaction();
        var batch = keys.keySet().stream().filter(k -> k.scope().equals(scope)).limit(limit).toList();
        return batch.stream().map(k -> new AddressKeyRetention.Candidate(k.reference(), state(k, keys.get(k))))
                .toList();
    }

    @Override
    public synchronized boolean destroyIfEligible(AddressCipher.Scope scope,
            AddressKeyRetention.Candidate candidate, String actor) throws GeneralSecurityException {
        requireNoTransaction();
        var key = new Key(scope, candidate.reference());
        if (destroyedBy.containsKey(key)) {
            return false;
        }
        var wrapped = keys.get(key);
        if (wrapped == null || candidate.state() == AddressKeyRetention.State.ACTIVE
                || state(key, wrapped) != candidate.state()) {
            throw new GeneralSecurityException("Ineligible test key");
        }
        destroyedBy.put(key, actor);
        confirmedUnused.remove(key);
        keys.remove(key);
        return true;
    }

    public synchronized int retainedCount() {
        return keys.size();
    }

    private void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new AssertionError("Key operation inside transaction");
        }
    }
}
