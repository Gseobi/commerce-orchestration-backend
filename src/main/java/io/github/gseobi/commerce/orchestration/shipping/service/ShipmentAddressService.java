package io.github.gseobi.commerce.orchestration.shipping.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantAccessApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentAddresses;
import java.security.GeneralSecurityException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class ShipmentAddressService implements ShipmentAddresses {
    private final MerchantAccessApplication access;
    private final ObjectProvider<AddressCipher.Keys> keys;
    private final TransactionOperations transactions;
    private final JdbcTemplate jdbc;

    @Override
    public void store(Snapshot s, String actor, byte[] address) throws GeneralSecurityException {
        transactions.executeWithoutResult(tx -> authorize(s, actor, false));
        var cipher = cipher();
        var scope = scope(s);
        var envelope = cipher.seal(scope, address);
        var rolledBack = new AtomicBoolean();
        try {
            transactions.executeWithoutResult(tx -> {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        rolledBack.set(status == STATUS_ROLLED_BACK);
                    }
                });
                authorize(s, actor, true);
                jdbc.update("""
                        insert into tenant_shipment_addresses
                            (merchant_id, order_id, shipment_id, address_version, key_ref, nonce, ciphertext)
                        values (?, ?, ?, ?, ?, ?, ?)
                        """, s.merchantId(), s.orderId(), s.shipmentId(), s.version(),
                        envelope.keyRef(), envelope.nonce(), envelope.ciphertext());
                audit(s, actor, "STORED");
            });
        } catch (RuntimeException failure) {
            // Never delete a key when the database commit outcome is unknown.
            if (rolledBack.get()) {
                cipher.discardUnused(scope, envelope.keyRef(), failure);
            }
            throw failure;
        }
    }

    @Override
    public byte[] open(Snapshot s, String actor) throws GeneralSecurityException {
        var envelope = transactions.execute(tx -> {
            authorize(s, actor, false);
            var stored = jdbc.query("""
                    select key_ref, nonce, ciphertext from tenant_shipment_addresses
                    where merchant_id = ? and order_id = ? and shipment_id = ? and address_version = ?
                    for share
                    """, (rs, row) -> new AddressCipher.Envelope(rs.getObject(1, UUID.class),
                    rs.getBytes(2), rs.getBytes(3)), s.merchantId(), s.orderId(), s.shipmentId(), s.version())
                    .stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.INVALID_ORDER_STATE));
            audit(s, actor, "OPEN_REQUESTED");
            return stored;
        });
        // Key resolution must not hold a DB lock. Recheck after that gap before disclosing bytes.
        return cipher().open(scope(s), envelope,
                () -> transactions.executeWithoutResult(tx -> verifyDisclosure(s, actor, envelope)));
    }

    @Override
    public void rotateWrappingKey(Snapshot s, String actor) throws GeneralSecurityException {
        UUID reference = transactions.execute(tx -> {
            authorize(s, actor, true);
            return jdbc.queryForList("""
                    select key_ref from tenant_shipment_addresses
                    where merchant_id = ? and order_id = ? and shipment_id = ? and address_version = ?
                    for share
                    """, UUID.class, s.merchantId(), s.orderId(), s.shipmentId(), s.version())
                    .stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.INVALID_ORDER_STATE));
        });
        // No address plaintext or data key crosses the provider boundary during rewrap.
        provider().rewrap(scope(s), reference, actor);
    }

    @Override
    public RetentionResult reconcileKeys(Snapshot s, String actor) throws GeneralSecurityException {
        transactions.executeWithoutResult(tx -> authorizeRetention(s, actor));
        if (!(provider() instanceof AddressKeyRetention.Inventory inventory)) {
            throw new GeneralSecurityException("Address key inventory unavailable");
        }
        return AddressKeyRetention.reconcile(inventory, scope(s), actor, () -> transactions.execute(tx -> {
            authorizeRetention(s, actor);
            return jdbc.queryForList("""
                    select key_ref from tenant_shipment_addresses
                    where merchant_id = ? and order_id = ? and shipment_id = ? and address_version = ?
                    """, UUID.class, s.merchantId(), s.orderId(), s.shipmentId(), s.version())
                    .stream().findFirst();
        }));
    }

    private void authorizeRetention(Snapshot s, String actor) {
        access.authorize(s.merchantId(), actor, MerchantPermission.WRITE);
        var rows = jdbc.queryForList("""
                select id from tenant_shipments where merchant_id = ? and order_id = ? and id = ? for share
                """, Long.class, s.merchantId(), s.orderId(), s.shipmentId());
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
        }
    }

    private void verifyDisclosure(Snapshot s, String actor, AddressCipher.Envelope envelope) {
        authorize(s, actor, false);
        var matches = jdbc.queryForList("""
                select 1 from tenant_shipment_addresses
                where merchant_id = ? and order_id = ? and shipment_id = ? and address_version = ?
                  and key_ref = ? and nonce = ? and ciphertext = ?
                for share
                """, Integer.class, s.merchantId(), s.orderId(), s.shipmentId(), s.version(),
                envelope.keyRef(), envelope.nonce(), envelope.ciphertext());
        if (matches.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
        }
    }

    private AddressCipher cipher() throws GeneralSecurityException {
        return new AddressCipher(provider());
    }

    private AddressCipher.Keys provider() throws GeneralSecurityException {
        var provider = keys.getIfAvailable();
        if (provider == null) {
            throw new GeneralSecurityException("Address key provider unavailable");
        }
        return provider;
    }

    private AddressCipher.Scope scope(Snapshot s) {
        return new AddressCipher.Scope(s.merchantId(), s.shipmentId(), s.version());
    }

    private void authorize(Snapshot s, String actor, boolean writing) {
        access.authorize(s.merchantId(), actor, MerchantPermission.WRITE);
        var rows = jdbc.queryForList("""
                select id from tenant_shipments
                where merchant_id = ? and order_id = ? and id = ? and status = 'PREPARED'
                """ + (writing ? " for update" : " for share"), Long.class, s.merchantId(), s.orderId(), s.shipmentId());
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
        }
    }

    private void audit(Snapshot s, String actor, String action) {
        jdbc.update("""
                insert into tenant_shipment_address_audit
                    (merchant_id, order_id, shipment_id, address_version, actor_id, action)
                values (?, ?, ?, ?, ?, ?)
                """, s.merchantId(), s.orderId(), s.shipmentId(), s.version(), actor, action);
    }
}
