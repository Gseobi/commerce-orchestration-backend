package io.github.gseobi.commerce.orchestration.orchestration.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances.StockBalance;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantLineOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderQuery;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.Candidate;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.DefinitiveFailure;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.Evidence;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.Unknown;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.settlement.api.TenantSettlementRequests;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchCommand;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Carrier;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Payment;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Snapshot;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchReview;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchReview.Result;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentPreparation;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentAddresses;
import io.github.gseobi.commerce.orchestration.shipping.service.SyntheticAddressKeys;
import org.springframework.context.annotation.Import;
import io.github.gseobi.commerce.orchestration.merchant.entity.MerchantMembership;
import io.github.gseobi.commerce.orchestration.merchant.entity.MembershipRole;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantMembershipRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Import(SyntheticAddressKeys.class)
@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest(properties = "app.tenant-settlement.enabled=true")
class TenantPaymentApprovalIntegrationTest extends TestcontainersIntegrationSupport {

    @MockitoBean private TenantPaymentApprovalVerifier verifier;
    @MockitoBean private RedispatchEvidenceReader redispatchEvidence;
    @Autowired private TenantPaymentApproval approval;
    @Autowired private TenantPaymentPreparation preparation;
    @Autowired private TenantOrderCommands orders;
    @Autowired private TenantCatalogApplication catalog;
    @Autowired private TenantStockBalances stock;
    @Autowired private TenantOrderQuery query;
    @Autowired private MerchantApplication merchants;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;
    @Autowired private TenantSettlementRequests settlements;

    @Test
    void recordsOnlyVerifiedApprovalAndRejectsReplayWithoutRepeatingAudit() {
        var payment = prepare("A");
        when(verifier.verify(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            Candidate candidate = invocation.getArgument(0);
            assertThat(candidate).isEqualTo(new Candidate(payment.merchant(), payment.order(), payment.id(),
                    new BigDecimal("10.25"), "KRW"));
            return Optional.of(new Evidence(candidate, "fixture-approval"));
        });

        confirm(payment);

        assertThat(query.getOrder(payment.merchant(), payment.order()).status()).isEqualTo("PAID");
        assertThat(jdbc.queryForMap("select status, provider_transaction_id, version from payments where id = ?",
                payment.id())).containsEntry("status", "APPROVED")
                .containsEntry("provider_transaction_id", "fixture-approval").containsEntry("version", 1L);
        assertError(() -> confirm(payment), ErrorCode.INVALID_ORDER_STATE);
        assertThat(approvalAudits()).isOne();
        Awaitility.await().atMost(awaitTimeout()).untilAsserted(() -> {
            assertThat(jdbc.queryForList("""
                    select status from settlements where merchant_id = ? and order_id = ?
                    """, String.class, payment.merchant(), payment.order())).containsExactly("REQUESTED");
            assertThat(jdbc.queryForObject("select status from outbox_events where order_id = ?",
                    String.class, payment.order())).isEqualTo("PUBLISHED");
        });
        settlements.request(payment.merchant(), payment.order());
        settlements.request(payment.merchant() + 1, payment.order());
        assertThat(jdbc.queryForObject("select count(*) from settlements", Long.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from notification_events", Long.class)).isOne();
        assertThat(jdbc.queryForObject("""
                select n.status from notification_events n join settlements s
                  on s.id = n.source_settlement_id and s.merchant_id = n.merchant_id and s.order_id = n.order_id
                where n.ownership_mode = 'TENANT' and n.merchant_id = ? and n.order_id = ?
                  and n.event_type = 'SETTLEMENT_REQUESTED' and n.template_key = 'tenant.settlement-requested.v1'
                """, String.class, payment.merchant(), payment.order())).isEqualTo("READY");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isOne();
        System.out.println("Approval replay: order=PAID, payment=APPROVED, settlement=REQUESTED, audit=1, outbox=1");
    }

    @Test
    void rejectsForeignOwnerAndMismatchedPaymentBeforeVerification() {
        var first = prepare("A");
        var second = prepare("B");
        assertError(() -> approval.confirm(second.merchant(), first.order(), first.id()), ErrorCode.ORDER_NOT_FOUND);
        assertError(() -> approval.confirm(first.merchant(), first.order(), second.id()), ErrorCode.PAYMENT_FAILED);
        verifyNoInteractions(verifier);
        assertPending(first);
        assertPending(second);
    }

    @Test
    void missingEvidenceCannotPromoteReady() {
        var payment = prepare("A");
        when(verifier.verify(any())).thenReturn(Optional.empty());
        assertError(() -> confirm(payment), ErrorCode.PAYMENT_FAILED);
        assertPending(payment);
        assertThat(approvalAudits()).isZero();
    }

    @ParameterizedTest
    @EnumSource(Mismatch.class)
    void rejectsEvidenceThatDoesNotBindToThePreparedPayment(Mismatch mismatch) {
        var payment = prepare("A");
        when(verifier.verify(any())).thenAnswer(invocation -> {
            Candidate expected = invocation.getArgument(0);
            var binding = new Candidate(
                    expected.merchantId() + (mismatch == Mismatch.MERCHANT ? 1 : 0),
                    expected.orderId() + (mismatch == Mismatch.ORDER ? 1 : 0),
                    expected.paymentId() + (mismatch == Mismatch.PAYMENT ? 1 : 0),
                    mismatch == Mismatch.AMOUNT ? BigDecimal.ONE : expected.amount(),
                    mismatch == Mismatch.CURRENCY ? "USD" : expected.currency());
            return Optional.of(new Evidence(binding, mismatch == Mismatch.REFERENCE ? " " : "fixture-approval"));
        });
        assertError(() -> confirm(payment), ErrorCode.PAYMENT_FAILED);
        assertPending(payment);
        assertThat(approvalAudits()).isZero();
    }

    @Test
    void rollsBackOrderWhenPaymentChangesDuringVerification() {
        var payment = prepare("A");
        when(verifier.verify(any())).thenAnswer(invocation -> {
            jdbc.update("update payments set amount = 11 where id = ?", payment.id());
            return Optional.of(new Evidence(invocation.getArgument(0), "fixture-stale"));
        });
        assertError(() -> confirm(payment), ErrorCode.PAYMENT_FAILED);
        assertPending(payment);
        assertThat(approvalAudits()).isZero();
    }

    @Test
    void duplicateProviderReferenceCannotApproveAnotherTenantPayment() {
        var first = prepare("A");
        var second = prepare("B");
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-duplicate")));
        confirm(first);
        assertError(() -> confirm(second), ErrorCode.PAYMENT_FAILED);
        assertPending(second);
        assertThat(approvalAudits()).isOne();
    }

    @Test
    void auditWriteFailureRollsBackBothTransitions() {
        var payment = prepare("A");
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-audit")));
        jdbc.execute("""
                alter table audit_logs add constraint ck_test_block_approval
                    check (action <> 'TENANT_PAYMENT_APPROVED')
                """);
        try {
            assertError(() -> confirm(payment), ErrorCode.PAYMENT_FAILED);
            assertPending(payment);
            assertThat(approvalAudits()).isZero();
        } finally {
            jdbc.execute("alter table audit_logs drop constraint ck_test_block_approval");
        }
    }

    @Test
    void outboxWriteFailureRollsBackOrderPaymentAndAudit() {
        var payment = prepare("A");
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-outbox")));
        jdbc.execute("""
                alter table outbox_events add constraint ck_test_block_settlement
                    check (event_type <> 'TENANT_SETTLEMENT_REQUESTED')
                """);
        try {
            assertError(() -> confirm(payment), ErrorCode.PAYMENT_FAILED);
            assertPending(payment);
            assertThat(approvalAudits()).isZero();
            assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isZero();
        } finally {
            jdbc.execute("alter table outbox_events drop constraint ck_test_block_settlement");
        }
    }

    @Test
    void verifierCannotRunInACallerTransaction() {
        var payment = prepare("A");
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> confirm(payment)))
                .isInstanceOf(IllegalTransactionStateException.class);
        verifyNoInteractions(verifier);
        assertPending(payment);
    }

    @Test
    void encryptsScopedAddressAndAuditsBeforeDisclosure(@Autowired SyntheticAddressKeys keys,
            @Autowired ShipmentAddresses addresses,
            @Autowired ShipmentPreparation shipping, @Autowired MerchantMembershipRepository memberships) throws Exception {
        var payment = preparedLine().payment();
        long merchant = payment.merchant();
        memberships.saveAndFlush(new MerchantMembership(merchant, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(merchant, "viewer", MembershipRole.VIEWER));
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-encrypted")));
        confirm(payment);
        long shipment = shipping.prepare(merchant, "operator", payment.order(), UUID.randomUUID()).shipmentId();
        var scope = new ShipmentAddresses.Snapshot(merchant, payment.order(), shipment, 1);
        byte[] address = "synthetic fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int initial = keys.retainedCount();
        addresses.store(scope, "operator", address);
        assertThat(keys.retainedCount()).isEqualTo(initial + 1);
        assertThatThrownBy(() -> addresses.store(scope, "operator", address))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(keys.retainedCount()).isEqualTo(initial + 1);
        assertThat(jdbc.queryForObject("select ciphertext from tenant_shipment_addresses where shipment_id = ?",
                byte[].class, shipment)).hasSize(address.length + 16);
        assertThatThrownBy(() -> addresses.open(scope, "viewer")).isInstanceOf(BusinessException.class);
        assertThat(addresses.open(scope, "operator")).isEqualTo(address);
        jdbc.execute("alter table tenant_shipment_address_audit add constraint reject_open check (false) not valid");
        try {
            var second = new ShipmentAddresses.Snapshot(merchant, payment.order(), shipment, 2);
            assertThatThrownBy(() -> addresses.store(second, "operator", address))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(keys.retainedCount()).isEqualTo(initial + 1);
            assertThatThrownBy(() -> addresses.open(scope, "operator"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("alter table tenant_shipment_address_audit drop constraint reject_open");
        }
        assertThat(jdbc.queryForObject("select count(*) from tenant_shipment_addresses where shipment_id = ?",
                Long.class, shipment)).isOne();
        assertThat(shipping.cancel(merchant, "operator", shipment, UUID.randomUUID())).isTrue();
        assertThatThrownBy(() -> addresses.open(scope, "operator")).isInstanceOf(BusinessException.class);
        assertThat(jdbc.queryForList("""
                select action from tenant_shipment_address_audit where shipment_id = ? order by id
                """, String.class, shipment)).containsExactly("STORED", "OPEN_REQUESTED");
    }

    @Test
    void rewrapPreservesSnapshotAndRestoringTheRowDoesNotReviveExpiredKeys(
            @Autowired SyntheticAddressKeys keys, @Autowired ShipmentAddresses addresses,
            @Autowired ShipmentPreparation shipping, @Autowired MerchantMembershipRepository memberships) throws Exception {
        var payment = preparedLine().payment();
        long merchant = payment.merchant();
        memberships.saveAndFlush(new MerchantMembership(merchant, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(merchant, "viewer", MembershipRole.VIEWER));
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-rewrap")));
        confirm(payment);
        long shipment = shipping.prepare(merchant, "operator", payment.order(), UUID.randomUUID()).shipmentId();
        var scope = new ShipmentAddresses.Snapshot(merchant, payment.order(), shipment, 1);
        byte[] address = {1, 2, 3};
        addresses.store(scope, "operator", address);
        String snapshot = "select key_ref, nonce, ciphertext from tenant_shipment_addresses where shipment_id = ?";
        var backup = jdbc.queryForMap(snapshot, shipment);
        UUID ref = (UUID) backup.get("key_ref");
        keys.advanceWrappingKey();
        assertThatThrownBy(() -> addresses.rotateWrappingKey(scope, "viewer")).isInstanceOf(BusinessException.class);
        assertThat(keys.rotatedBy(ref)).isNull();
        addresses.rotateWrappingKey(scope, "operator");
        addresses.rotateWrappingKey(scope, "operator");
        assertThat(keys.rotatedBy(ref)).isEqualTo("operator");
        assertThat(addresses.open(scope, "operator")).isEqualTo(address);
        var current = jdbc.queryForMap(snapshot, shipment);
        assertThat(current.get("key_ref")).isEqualTo(ref);
        assertThat((byte[]) current.get("ciphertext")).isEqualTo((byte[]) backup.get("ciphertext"));
        keys.expire(ref);
        assertThat(jdbc.update("delete from tenant_shipment_addresses where key_ref = ?", ref)).isOne();
        jdbc.update("""
                insert into tenant_shipment_addresses
                    (merchant_id, order_id, shipment_id, address_version, key_ref, nonce, ciphertext)
                values (?, ?, ?, 1, ?, ?, ?)
                """, merchant, payment.order(), shipment, ref, backup.get("nonce"), backup.get("ciphertext"));
        assertThatThrownBy(() -> addresses.open(scope, "operator"))
                .isInstanceOf(java.security.GeneralSecurityException.class);
        assertThatThrownBy(() -> addresses.rotateWrappingKey(scope, "operator"))
                .isInstanceOf(java.security.GeneralSecurityException.class);
    }

    @Test
    void addressDisclosureRechecksChangesCommittedDuringKeyResolution(@Autowired SyntheticAddressKeys keys,
            @Autowired ShipmentAddresses addresses, @Autowired ShipmentPreparation shipping,
            @Autowired MerchantMembershipRepository memberships) throws Exception {
        var payment = preparedLine().payment();
        long merchant = payment.merchant();
        var operator = memberships.saveAndFlush(new MerchantMembership(merchant, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(merchant, "backup", MembershipRole.OPERATOR));
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-key-window")));
        confirm(payment);
        long shipment = shipping.prepare(merchant, "operator", payment.order(), UUID.randomUUID()).shipmentId();
        var first = new ShipmentAddresses.Snapshot(merchant, payment.order(), shipment, 1);
        var second = new ShipmentAddresses.Snapshot(merchant, payment.order(), shipment, 2);
        byte[] address = "synthetic address".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        addresses.store(first, "operator", address);
        addresses.store(second, "operator", address);

        keys.onNextResolution(() -> {
            operator.revoke();
            memberships.saveAndFlush(operator);
        });
        assertThatThrownBy(() -> addresses.open(first, "operator")).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.FORBIDDEN);

        keys.onNextResolution(() -> assertThat(jdbc.update("""
                delete from tenant_shipment_addresses where shipment_id = ? and address_version = 1
                """, shipment)).isOne());
        assertThatThrownBy(() -> addresses.open(first, "backup")).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_ORDER_STATE);

        keys.onNextResolution(() -> assertThat(shipping.cancel(merchant, "backup", shipment, UUID.randomUUID())).isTrue());
        assertThatThrownBy(() -> addresses.open(second, "backup")).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_ORDER_STATE);
        assertThat(jdbc.queryForObject("""
                select count(*) from tenant_shipment_address_audit where shipment_id = ? and action = 'OPEN_REQUESTED'
                """, Long.class, shipment)).isEqualTo(3L);
    }

    @Test
    void addressSnapshotsRequireThePreparedOwnerAndCannotBeOverwritten(
            @Autowired ShipmentPreparation shipping, @Autowired MerchantMembershipRepository memberships) {
        var payment = preparedLine().payment();
        long merchant = payment.merchant();
        long order = payment.order();
        memberships.saveAndFlush(new MerchantMembership(merchant, "operator", MembershipRole.OPERATOR));
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-address-approved")));
        confirm(payment);
        long shipment = shipping.prepare(merchant, "operator", order, UUID.randomUUID()).shipmentId();
        long foreign = merchants.registerMerchant(new MerchantRegistrationCommand("B", "B", "UTC")).id();
        String insert = """
                insert into tenant_shipment_addresses
                    (merchant_id, order_id, shipment_id, address_version, key_ref, nonce, ciphertext)
                values (?, ?, ?, ?, ?, ?, ?)
                """;
        var key = UUID.randomUUID();
        var nonce = new byte[12];
        var payload = new byte[48];
        assertThatThrownBy(() -> jdbc.update(insert, foreign, order, shipment, 1, key, nonce, payload))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.update(insert, merchant, order, shipment, 1, key, nonce, payload)).isOne();
        assertThatThrownBy(() -> jdbc.update(insert, merchant, order, shipment, 2, key, nonce, payload))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insert, merchant, order, shipment, 1, UUID.randomUUID(), nonce, payload))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update tenant_shipment_addresses set nonce = ? where key_ref = ?",
                nonce, key)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insert, merchant, order, shipment, 2, UUID.randomUUID(), nonce, new byte[16]))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void preparesOneParcelOnlyForAuthorizedCommittedLineOrder(
            @Autowired ShipmentPreparation shipping, @Autowired MerchantMembershipRepository memberships) {
        var line = preparedLine();
        var payment = line.payment();
        long merchant = payment.merchant();
        long order = payment.order();
        UUID key = UUID.randomUUID();
        memberships.saveAndFlush(new MerchantMembership(merchant, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(merchant, "viewer", MembershipRole.VIEWER));
        assertError(() -> shipping.prepare(merchant, "operator", order, key), ErrorCode.INVALID_ORDER_STATE);
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-line-approved")));
        confirm(payment);
        assertError(() -> shipping.prepare(merchant, "viewer", order, key), ErrorCode.FORBIDDEN);
        long foreign = merchants.registerMerchant(new MerchantRegistrationCommand("B", "B", "UTC")).id();
        memberships.saveAndFlush(new MerchantMembership(foreign, "operator", MembershipRole.OPERATOR));
        assertError(() -> shipping.prepare(foreign, "operator", order, key), ErrorCode.INVALID_ORDER_STATE);
        transactions.executeWithoutResult(tx -> {
            shipping.prepare(merchant, "operator", order, key);
            tx.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("select count(*) from tenant_shipments", Long.class)).isZero();
        var prepared = shipping.prepare(merchant, "operator", order, key);
        assertThat(shipping.prepare(merchant, "operator", order, key)).isEqualTo(prepared);
        assertError(() -> shipping.prepare(merchant, "operator", order, UUID.randomUUID()), ErrorCode.INVALID_ORDER_STATE);
        assertThat(jdbc.queryForObject("select quantity from tenant_parcel_lines where parcel_id = ?",
                Integer.class, prepared.parcelId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from tenant_shipments", Long.class)).isOne();
        assertThat(balance(line)).contains(new StockBalance(8, 0));
    }

    @Test
    void deliveryMilestonesCommitBothAudienceIntentsOnlyOnce(
            @Autowired ShipmentPreparation shipping, @Autowired MerchantMembershipRepository memberships) {
        var payment = preparedLine().payment();
        long merchant = payment.merchant();
        long order = payment.order();
        long foreign = merchants.registerMerchant(new MerchantRegistrationCommand("B", "B", "UTC")).id();
        memberships.saveAndFlush(new MerchantMembership(merchant, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(foreign, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(merchant, "viewer", MembershipRole.VIEWER));
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-line-approved")));
        confirm(payment);
        long id = shipping.prepare(merchant, "operator", order, UUID.randomUUID()).shipmentId();
        var transit = ShipmentPreparation.Status.IN_TRANSIT;
        var delivered = ShipmentPreparation.Status.DELIVERED;
        String intents = """
                select milestone || ':' || audience from tenant_delivery_intents
                where merchant_id = ? and order_id = ? and shipment_id = ?
                """;
        assertError(() -> shipping.advance(merchant, "viewer", order, id, transit), ErrorCode.FORBIDDEN);
        assertThat(shipping.advance(foreign, "operator", order, id, transit)).isFalse();
        assertThat(shipping.advance(merchant, "operator", order + 1, id, transit)).isFalse();
        assertThat(shipping.advance(merchant, "operator", order, id, delivered)).isFalse();
        transactions.executeWithoutResult(tx -> {
            assertThat(shipping.advance(merchant, "operator", order, id, transit)).isTrue();
            assertThat(jdbc.queryForList(intents, String.class, merchant, order, id)).hasSize(2);
            tx.setRollbackOnly();
        });
        assertThat(jdbc.queryForList(intents, String.class, merchant, order, id)).isEmpty();
        assertThat(shipping.advance(merchant, "operator", order, id, transit)).isTrue();
        assertThat(shipping.advance(merchant, "operator", order, id, transit)).isTrue();
        assertThat(shipping.cancel(merchant, "operator", id, UUID.randomUUID())).isFalse();
        assertThat(shipping.advance(merchant, "operator", order, id, delivered)).isTrue();
        assertThat(shipping.advance(merchant, "operator", order, id, delivered)).isTrue();
        assertThat(shipping.advance(merchant, "operator", order, id, transit)).isFalse();
        assertThat(shipping.status(merchant, "viewer", id)).contains(delivered);
        assertThat(jdbc.queryForList(intents, String.class, merchant, order, id)).containsExactlyInAnyOrder(
                "IN_TRANSIT:CUSTOMER", "IN_TRANSIT:MERCHANT", "DELIVERED:CUSTOMER", "DELIVERED:MERCHANT");
    }

    @Test
    void cancellingShipmentIsScopedAndDoesNotReversePaymentOrInventory(
            @Autowired ShipmentPreparation shipping, @Autowired MerchantMembershipRepository memberships) {
        var line = preparedLine();
        var payment = line.payment();
        long merchant = payment.merchant();
        long foreign = merchants.registerMerchant(new MerchantRegistrationCommand("B", "B", "UTC")).id();
        memberships.saveAndFlush(new MerchantMembership(merchant, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(foreign, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(merchant, "viewer", MembershipRole.VIEWER));
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-line-approved")));
        confirm(payment);
        String requests = """
                select id from outbox_events where order_id = ? and event_type = 'TENANT_SETTLEMENT_REQUESTED'
                """;
        Long originalRequest = jdbc.queryForObject(requests, Long.class, payment.order());
        UUID key = UUID.randomUUID(), cancellation = UUID.randomUUID();
        long id = shipping.prepare(merchant, "operator", payment.order(), key).shipmentId();
        assertThat(shipping.status(merchant, "viewer", id)).contains(ShipmentPreparation.Status.PREPARED);
        assertThat(shipping.status(foreign, "operator", id)).isEmpty();
        assertThat(shipping.checkRedispatch(merchant, "operator", payment.order(), id))
                .isEqualTo(ShipmentPreparation.RedispatchCheck.BLOCKED);
        assertError(() -> shipping.checkRedispatch(merchant, "viewer", payment.order(), id), ErrorCode.FORBIDDEN);
        assertError(() -> shipping.checkRedispatch(foreign, "operator", payment.order(), id),
                ErrorCode.INVALID_ORDER_STATE);
        assertThat(shipping.cancel(foreign, "operator", id, cancellation)).isFalse();
        assertError(() -> shipping.cancel(merchant, "viewer", id, cancellation), ErrorCode.FORBIDDEN);
        transactions.executeWithoutResult(tx -> {
            assertThat(shipping.cancel(merchant, "operator", id, cancellation)).isTrue();
            tx.setRollbackOnly();
        });
        assertThat(shipping.status(merchant, "viewer", id)).contains(ShipmentPreparation.Status.PREPARED);
        assertThat(shipping.cancel(merchant, "operator", id, cancellation)).isTrue();
        assertThat(shipping.cancel(merchant, "operator", id, cancellation)).isTrue();
        assertThat(shipping.cancel(merchant, "operator", id, UUID.randomUUID())).isFalse();
        assertThat(shipping.status(merchant, "viewer", id)).contains(ShipmentPreparation.Status.CANCELLED);
        assertThat(shipping.checkRedispatch(merchant, "operator", payment.order(), id + 1))
                .isEqualTo(ShipmentPreparation.RedispatchCheck.BLOCKED);
        assertThat(shipping.checkRedispatch(merchant, "operator", payment.order(), id))
                .isEqualTo(ShipmentPreparation.RedispatchCheck.EXTERNAL_VERIFICATION_REQUIRED);
        assertThat(jdbc.queryForObject("select count(*) from tenant_shipments", Long.class)).isOne();
        assertError(() -> shipping.prepare(merchant, "operator", payment.order(), key), ErrorCode.INVALID_ORDER_STATE);
        assertError(() -> shipping.prepare(merchant, "operator", payment.order(), UUID.randomUUID()),
                ErrorCode.INVALID_ORDER_STATE);
        assertThat(jdbc.queryForObject("select status from payments where id = ?", String.class, payment.id()))
                .isEqualTo("APPROVED");
        assertThat(stockMovements(line)).containsExactly("RESERVED", "COMMITTED");
        assertThat(jdbc.queryForList(requests, Long.class, payment.order())).containsExactly(originalRequest);
        Awaitility.await().atMost(awaitTimeout()).untilAsserted(() ->
                assertThat(jdbc.queryForList("select status from settlements where merchant_id = ? and order_id = ?",
                        String.class, merchant, payment.order())).containsExactly("REQUESTED"));
        assertThat(jdbc.queryForObject("select cancelled_by from tenant_shipments where id = ?", String.class, id))
                .isEqualTo("operator");
        assertThat(query.getOrder(merchant, payment.order()).status()).isEqualTo("PAID");
        assertThat(balance(line)).contains(new StockBalance(8, 0));
    }

    @Test
    void redispatchReviewRequiresLiveScopedEvidenceAndNeverCreatesANewShipment(
            @Autowired RedispatchReview review, @Autowired ShipmentPreparation shipping,
            @Autowired MerchantMembershipRepository memberships) {
        var line = preparedLine();
        var payment = line.payment();
        long merchant = payment.merchant();
        var operator = memberships.saveAndFlush(new MerchantMembership(merchant, "operator", MembershipRole.OPERATOR));
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-redispatch")));
        confirm(payment);
        long id = shipping.prepare(merchant, "operator", payment.order(), UUID.randomUUID()).shipmentId();
        java.util.function.Supplier<Result> assess = () -> review.assess(merchant, "operator", payment.order(), id);
        assertThat(assess.get()).isEqualTo(Result.BLOCKED);
        verifyNoInteractions(redispatchEvidence);
        assertThat(shipping.cancel(merchant, "operator", id, UUID.randomUUID())).isTrue();
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> assess.get()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(assess.get()).isEqualTo(Result.MANUAL_REVIEW);

        Instant until = Instant.now().plusSeconds(120);
        var prior = new java.util.concurrent.atomic.AtomicReference<Snapshot>();
        when(redispatchEvidence.read(any()))
                .thenAnswer(call -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    var snapshot = new Snapshot(call.getArgument(0), Payment.APPROVED_UNREFUNDED,
                            Carrier.NOT_ACCEPTED, until);
                    prior.set(snapshot);
                    return snapshot;
                })
                .thenAnswer(call -> prior.get())
                .thenAnswer(call -> new Snapshot(call.getArgument(0), Payment.REFUNDED_OR_REVERSED,
                        Carrier.NOT_ACCEPTED, until))
                .thenAnswer(call -> new Snapshot(call.getArgument(0), Payment.APPROVED_UNREFUNDED,
                        Carrier.ACCEPTED, until))
                .thenAnswer(call -> new Snapshot(call.getArgument(0), Payment.APPROVED_UNREFUNDED,
                        Carrier.UNKNOWN, until))
                .thenAnswer(call -> new Snapshot(call.getArgument(0), Payment.APPROVED_UNREFUNDED,
                        Carrier.NOT_ACCEPTED, Instant.EPOCH))
                .thenThrow(new IllegalStateException("lookup unavailable"))
                .thenAnswer(call -> {
                    operator.revoke();
                    memberships.saveAndFlush(operator);
                    return new Snapshot(call.getArgument(0), Payment.APPROVED_UNREFUNDED, Carrier.NOT_ACCEPTED, until);
                });

        assertThat(assess.get()).isEqualTo(Result.ELIGIBLE_FOR_APPROVAL);
        assertThat(assess.get()).as("replayed snapshot").isEqualTo(Result.MANUAL_REVIEW);
        assertThat(assess.get()).as("refund").isEqualTo(Result.BLOCKED);
        assertThat(assess.get()).as("accepted booking").isEqualTo(Result.BLOCKED);
        assertThat(assess.get()).as("unknown booking").isEqualTo(Result.MANUAL_REVIEW);
        assertThat(assess.get()).as("expired snapshot").isEqualTo(Result.MANUAL_REVIEW);
        assertThat(assess.get()).as("unavailable reader").isEqualTo(Result.MANUAL_REVIEW);
        assertError(() -> assess.get(), ErrorCode.FORBIDDEN);
        assertThat(jdbc.queryForList("select status from tenant_shipments where order_id = ?", String.class,
                payment.order())).containsExactly("CANCELLED");
        assertThat(stockMovements(line)).containsExactly("RESERVED", "COMMITTED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void concurrentRedispatchCreatesOnlyOneSuccessorAndNeverRepeatsCommerceEffects(
            boolean sameKey, @Autowired RedispatchCommand command, @Autowired ShipmentPreparation shipping,
            @Autowired MerchantMembershipRepository memberships) throws Exception {
        var line = preparedLine();
        var payment = line.payment();
        long merchant = payment.merchant();
        long order = payment.order();
        memberships.saveAndFlush(new MerchantMembership(merchant, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(merchant, "viewer", MembershipRole.VIEWER));
        when(verifier.verify(any())).thenAnswer(call ->
                Optional.of(new Evidence(call.getArgument(0), "fixture-redispatch-command")));
        confirm(payment);
        Long settlementEvent = jdbc.queryForObject("select id from outbox_events where order_id = ?", Long.class, order);
        var first = shipping.prepare(merchant, "operator", order, UUID.randomUUID());
        long source = first.shipmentId();
        assertThat(shipping.cancel(merchant, "operator", source, UUID.randomUUID())).isTrue();

        UUID key = UUID.randomUUID();
        assertError(() -> command.redispatch(merchant, "viewer", order, source, key, "replacement"),
                ErrorCode.FORBIDDEN);
        verifyNoInteractions(redispatchEvidence);
        assertError(() -> command.redispatch(merchant, "operator", order, source, key, "replacement"),
                ErrorCode.INVALID_ORDER_STATE);
        when(redispatchEvidence.read(any())).thenAnswer(call -> new Snapshot(call.getArgument(0),
                Payment.REFUNDED_OR_REVERSED, Carrier.NOT_ACCEPTED, Instant.now().plusSeconds(120)));
        assertError(() -> command.redispatch(merchant, "operator", order, source, key, "replacement"),
                ErrorCode.INVALID_ORDER_STATE);
        when(redispatchEvidence.read(any())).thenAnswer(call -> new Snapshot(call.getArgument(0),
                Payment.APPROVED_UNREFUNDED, Carrier.NOT_ACCEPTED, Instant.EPOCH));
        assertError(() -> command.redispatch(merchant, "operator", order, source, key, "replacement"),
                ErrorCode.INVALID_ORDER_STATE);
        assertThat(jdbc.queryForObject("select count(*) from tenant_shipments", Long.class)).isOne();

        when(redispatchEvidence.read(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new Snapshot(call.getArgument(0), Payment.APPROVED_UNREFUNDED, Carrier.NOT_ACCEPTED,
                    Instant.now().plusSeconds(120));
        });
        var start = new CyclicBarrier(2);
        UUID otherKey = sameKey ? key : UUID.randomUUID();
        try (var workers = Executors.newFixedThreadPool(2)) {
            var left = workers.submit(() -> attemptRedispatch(command, merchant, order, source, key, start));
            var right = workers.submit(() -> attemptRedispatch(command, merchant, order, source, otherKey, start));
            var a = left.get(30, TimeUnit.SECONDS);
            var b = right.get(30, TimeUnit.SECONDS);
            if (sameKey) {
                assertThat(a).isPresent().isEqualTo(b);
            } else {
                assertThat(a.isPresent()).isNotEqualTo(b.isPresent());
            }
            var successor = a.or(() -> b).orElseThrow();
            UUID winner = a.isPresent() ? key : otherKey;
            assertThat(successor.shipmentId()).isNotEqualTo(source);
            assertThat(successor.parcelId()).isNotEqualTo(first.parcelId());
            assertThat(jdbc.queryForList("select status from tenant_shipments where order_id = ? order by id",
                    String.class, order)).containsExactly("CANCELLED", "PREPARED");
            assertThat(jdbc.queryForObject("""
                    select count(*) from tenant_shipments
                    where id = ? and previous_shipment_id = ? and redispatch_reason = 'replacement'
                      and request_id = ? and prepared_by = 'operator' and evidence_id is not null
                      and evidence_valid_until is not null
                    """, Long.class, successor.shipmentId(), source, winner)).isOne();
            assertThat(jdbc.queryForList("""
                    select parcel_id from tenant_parcel_lines
                    where order_id = ? and sku_id = ? and quantity = 2 order by parcel_id
                    """, Long.class, order, line.sku())).containsExactly(first.parcelId(), successor.parcelId());

            org.mockito.Mockito.reset(redispatchEvidence);
            assertThat(command.redispatch(merchant, "operator", order, source, winner, "replacement"))
                    .isEqualTo(successor);
            verifyNoInteractions(redispatchEvidence);
            assertError(() -> command.redispatch(merchant, "operator", order, source, winner, "changed"),
                    ErrorCode.INVALID_ORDER_STATE);
            assertError(() -> shipping.prepare(merchant, "operator", order, winner), ErrorCode.INVALID_ORDER_STATE);
            assertThatThrownBy(() -> jdbc.update("""
                    update tenant_shipments set status = 'CANCELLED', cancelled_by = 'operator',
                        cancellation_id = ?, cancelled_at = statement_timestamp(), redispatch_reason = 'changed'
                    where id = ?
                    """, UUID.randomUUID(), successor.shipmentId()))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(shipping.cancel(merchant, "operator", successor.shipmentId(), UUID.randomUUID())).isTrue();
            assertThat(command.redispatch(merchant, "operator", order, source, winner, "replacement"))
                    .isEqualTo(successor);
            assertError(() -> shipping.prepare(merchant, "operator", order, UUID.randomUUID()),
                    ErrorCode.INVALID_ORDER_STATE);
            assertThat(shipping.checkRedispatch(merchant, "operator", order, source))
                    .isEqualTo(ShipmentPreparation.RedispatchCheck.BLOCKED);
            assertThat(shipping.checkRedispatch(merchant, "operator", order, successor.shipmentId()))
                    .isEqualTo(ShipmentPreparation.RedispatchCheck.EXTERNAL_VERIFICATION_REQUIRED);
        }
        assertThat(jdbc.queryForList("select status from payments where order_id = ?", String.class, order))
                .containsExactly("APPROVED");
        assertThat(approvalAudits()).isOne();
        assertThat(balance(line)).contains(new StockBalance(8, 0));
        assertThat(stockMovements(line)).containsExactly("RESERVED", "COMMITTED");
        assertThat(jdbc.queryForList("select id from outbox_events where order_id = ?", Long.class, order))
                .containsExactly(settlementEvent);
        Awaitility.await().atMost(awaitTimeout()).untilAsserted(() ->
                assertThat(jdbc.queryForList("select status from settlements where order_id = ?", String.class, order))
                        .containsExactly("REQUESTED"));
    }

    private Optional<ShipmentPreparation.Prepared> attemptRedispatch(RedispatchCommand command, long merchant,
            long order, long source, UUID key, CyclicBarrier start) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        try {
            return Optional.of(command.redispatch(merchant, "operator", order, source, key, "replacement"));
        } catch (BusinessException rejected) {
            assertThat(rejected.getErrorCode()).isEqualTo(ErrorCode.INVALID_ORDER_STATE);
            return Optional.empty();
        }
    }

    @Test
    void existingApprovalEntryPointCommitsReservationsAndRejectsOppositeOutcome() {
        var line = preparedLine();
        var payment = line.payment();
        when(verifier.verify(any())).thenAnswer(invocation ->
                Optional.of(new Evidence(invocation.getArgument(0), "fixture-line-approved")));
        confirm(payment);

        assertThat(query.getOrder(payment.merchant(), payment.order()).status()).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("select status from payments where id = ?", String.class, payment.id()))
                .isEqualTo("APPROVED");
        assertThat(balance(line)).contains(new StockBalance(8, 0));
        assertThat(stockMovements(line)).containsExactly("RESERVED", "COMMITTED");
        assertThat(approvalAudits()).isOne();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isOne();

        assertError(() -> resolve(payment), ErrorCode.INVALID_ORDER_STATE);
        assertThat(stockMovements(line)).containsExactly("RESERVED", "COMMITTED");
    }

    @Test
    void unresolvedThenDefinitivelyFailedRetainsThenReleasesReservation() {
        var line = preparedLine();
        var payment = line.payment();
        when(verifier.verifyOutcome(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return Unknown.UNRESOLVED;
        });
        assertThat(resolve(payment)).isEqualTo(TenantPaymentApproval.Resolution.UNRESOLVED);
        assertPending(payment);
        assertThat(balance(line)).contains(new StockBalance(10, 2));
        assertThat(stockMovements(line)).containsExactly("RESERVED");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isZero();

        when(verifier.verifyOutcome(any())).thenAnswer(invocation ->
                new DefinitiveFailure(invocation.getArgument(0)));
        assertThat(resolve(payment)).isEqualTo(TenantPaymentApproval.Resolution.DEFINITIVE_FAILURE);
        assertThat(query.getOrder(payment.merchant(), payment.order()).status()).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("select status from payments where id = ?", String.class, payment.id()))
                .isEqualTo("FAILED");
        assertThat(balance(line)).contains(new StockBalance(10, 0));
        assertThat(stockMovements(line)).containsExactly("RESERVED", "RELEASED");
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where action = 'TENANT_PAYMENT_FAILED'
                """, Long.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isZero();

        assertError(() -> confirm(payment), ErrorCode.INVALID_ORDER_STATE);
        assertThat(stockMovements(line)).containsExactly("RESERVED", "RELEASED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void auditWriteFailureRollsBackLineOutcomeAndStock(boolean approved) {
        var line = preparedLine();
        when(verifier.verifyOutcome(any())).thenAnswer(invocation -> approved
                ? new Evidence(invocation.getArgument(0), "fixture-line-audit")
                : new DefinitiveFailure(invocation.getArgument(0)));
        jdbc.execute("""
                alter table audit_logs add constraint ck_test_block_line_outcome
                    check (action not in ('TENANT_PAYMENT_APPROVED', 'TENANT_PAYMENT_FAILED'))
                """);
        try {
            assertError(() -> resolve(line.payment()), ErrorCode.PAYMENT_FAILED);
            assertPending(line.payment());
            assertThat(balance(line)).contains(new StockBalance(10, 2));
            assertThat(stockMovements(line)).containsExactly("RESERVED");
            assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isZero();
        } finally {
            jdbc.execute("alter table audit_logs drop constraint ck_test_block_line_outcome");
        }
    }

    private PreparedLine preparedLine() {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand("A", "A", "UTC")).id();
        long store = merchants.registerStore(new StoreRegistrationCommand(merchant, "STORE", "Store")).id();
        long product = catalog.registerProduct(merchant, "Product");
        long sku = catalog.registerSku(merchant, product, "SKU-1", new BigDecimal("5.00"), "KRW");
        assertThat(stock.open(merchant, store, sku, 10L)).isTrue();
        long order = orders.createLineOrder(merchant, UUID.randomUUID(), new CreateTenantLineOrderCommand(
                store, "customer", List.of(new CreateTenantLineOrderCommand.Item(sku, 2)))).order().orderId();
        return new PreparedLine(new Prepared(merchant, order, preparation.prepare(merchant, order)), store, sku);
    }

    private Optional<StockBalance> balance(PreparedLine line) {
        return stock.find(line.payment().merchant(), line.store(), line.sku());
    }

    private List<String> stockMovements(PreparedLine line) {
        return jdbc.queryForList("""
                select movement_kind from inventory_stock_movements
                where merchant_id = ? and order_id = ? order by id
                """, String.class, line.payment().merchant(), line.payment().order());
    }

    private TenantPaymentApproval.Resolution resolve(Prepared payment) {
        return approval.resolve(payment.merchant(), payment.order(), payment.id());
    }

    private record PreparedLine(Prepared payment, long store, long sku) {
    }

    private void assertPending(Prepared payment) {
        assertThat(query.getOrder(payment.merchant(), payment.order()).status()).isEqualTo("PAYMENT_PENDING");
        assertThat(jdbc.queryForMap("select status, provider_transaction_id from payments where id = ?", payment.id()))
                .containsEntry("status", "READY").containsEntry("provider_transaction_id", null);
    }

    private Long approvalAudits() {
        return jdbc.queryForObject("select count(*) from audit_logs where action = 'TENANT_PAYMENT_APPROVED'", Long.class);
    }

    private void confirm(Prepared payment) {
        approval.confirm(payment.merchant(), payment.order(), payment.id());
    }

    private void assertError(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(code);
    }

    private Prepared prepare(String code) {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand(code, code, "UTC")).id();
        long store = merchants.registerStore(new StoreRegistrationCommand(merchant, "STORE", "Store")).id();
        long order = orders.create(merchant, new CreateTenantOrderCommand(store, "fixture",
                new BigDecimal("10.25"), "KRW")).orderId();
        return new Prepared(merchant, order, preparation.prepare(merchant, order));
    }

    private record Prepared(long merchant, long order, long id) {
    }

    private enum Mismatch {
        MERCHANT, ORDER, PAYMENT, AMOUNT, CURRENCY, REFERENCE
    }
}
