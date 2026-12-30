package io.github.gseobi.commerce.orchestration.outbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.admin.api.TenantSettlementDeadLetterApplication;
import io.github.gseobi.commerce.orchestration.admin.api.TenantSettlementRecoveryApplication;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;

import io.github.gseobi.commerce.orchestration.config.OutboxProperties;
import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.entity.MerchantMembership;
import io.github.gseobi.commerce.orchestration.merchant.entity.MembershipRole;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantMembershipRepository;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishResult;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementDeadLetterQuery.DeadLetter;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementOutbox;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementRecovery;
import io.github.gseobi.commerce.orchestration.settlement.api.TenantSettlementRequests;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest
class TenantSettlementLeaseIntegrationTest extends TestcontainersIntegrationSupport {

    @Autowired private TenantSettlementDeliveryStore store;
    @Autowired private TenantSettlementOutbox outbox;
    @Autowired private TenantSettlementRecovery recovery;
    @Autowired private TenantSettlementRecoveryApplication operatorRecovery;
    @Autowired private TenantSettlementDeadLetterApplication operatorDeadLetters;
    @Autowired private MerchantMembershipRepository memberships;
    @Autowired private TenantSettlementRequests settlements;
    @Autowired private MerchantApplication merchants;
    @Autowired private TenantOrderCommands orders;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void invalidScopeCannotReachPublisherEvenAfterRequeue(@Autowired OutboxProperties properties) {
        var event = prepareRequest();
        var relay = new TenantSettlementRelay(store, message -> {
            throw new AssertionError("Invalid tenant scope reached publisher");
        }, properties);
        long merchant = event.merchantId();
        long order = event.orderId();
        String format = "{\"merchantId\":%d,\"orderId\":%d}";
        for (String payload : List.of(format.formatted(merchant + 1, order), format.formatted(merchant, order + 1),
                "{\"merchantId\":0," + format.formatted(merchant, order).substring(1), "{}", "{")) {
            jdbc.update("update outbox_events set payload = ? where order_id = ?", payload, order);
            assertThat(relay.publishNext()).isTrue();
            var dead = store.findAfter(merchant, 0).getFirst();
            assertThat(dead.failureCode()).isEqualTo("INVALID_EVENT_SCOPE");
            assertThat(store.requeue(merchant, dead.outboxId(), dead.version())).isTrue();
        }
        jdbc.update("update outbox_events set payload = ? where order_id = ?", format.formatted(merchant, order), order);
        var valid = new TenantSettlementRelay(store, message -> OutboxPublishResult.success(), properties);
        assertThat(valid.publishNext()).isTrue();
        assertThat(jdbc.queryForObject("select status from outbox_events where order_id = ?", String.class, order))
                .isEqualTo("PUBLISHED");
    }

    @Test
    void stockRetriesAreIsolatedFromSettlementAndFenceExpiredWorkers(
            @Autowired TenantStockShortageDeliveryStore stock) {
        var event = prepareRequest();
        assertThat(stock.claim()).isEmpty();
        jdbc.update("""
                insert into outbox_events
                    (ownership_mode, merchant_id, order_id, topic, event_type, payload, status, created_at, updated_at)
                values ('TENANT', ?, ?, 'commerce.tenant.stock.shortage', 'TENANT_STOCK_SHORTAGE',
                    '{}', 'READY', current_timestamp, current_timestamp)
                """, event.merchantId(), event.orderId());
        var stale = stock.claim().orElseThrow();
        assertThat(store.finish(stale, OutboxPublishResult.success(), false, 0)).isFalse();
        jdbc.update("update outbox_events set lease_until = current_timestamp where id = ?", stale.id());
        var current = stock.claim().orElseThrow();
        assertThat(stock.finish(stale, OutboxPublishResult.success(), false, 0)).isFalse();
        var failure = OutboxPublishResult.failure("Timeout", "simulated");
        assertThat(stock.finish(current, failure, false, 60000)).isTrue();
        assertThat(stock.claim()).isEmpty();
        jdbc.update("update outbox_events set next_attempt_at = current_timestamp where id = ?", current.id());
        var retry = stock.claim().orElseThrow();
        assertThat(retry.retryCount()).isOne();
        assertThat(stock.finish(retry, failure, true, 0)).isTrue();
        assertThat(jdbc.queryForObject("select status from outbox_events where id = ?", String.class, retry.id()))
                .isEqualTo("DEAD_LETTER");
        assertThat(stock.claim()).isEmpty();
        assertThat(store.claim().orElseThrow().id()).isNotEqualTo(retry.id());
    }

    @Test
    void recoversExpiredLeaseAndFencesPreviousWorker() throws Exception {
        var event = prepareRequest();
        var start = new CompletableFuture<Void>();
        var first = start.thenApplyAsync(ignored -> store.claim());
        var second = start.thenApplyAsync(ignored -> store.claim());
        start.complete(null);
        var claims = Stream.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))
                .flatMap(Optional::stream).toList();
        assertThat(claims).hasSize(1);
        var interrupted = claims.getFirst();
        assertThat(store.claim()).isEmpty();

        // Simulate broker delivery before the original worker died without completing its lease.
        settlements.request(event.merchantId(), event.orderId());
        jdbc.update("update outbox_events set lease_until = current_timestamp where id = ?", interrupted.id());
        assertThat(store.finish(interrupted, OutboxPublishResult.success(), false, 0)).isFalse();
        var recovered = store.claim().orElseThrow();
        assertThat(recovered.id()).isEqualTo(interrupted.id());
        assertThat(recovered.version()).isGreaterThan(interrupted.version());

        settlements.request(event.merchantId(), event.orderId());
        assertThat(store.finish(interrupted, OutboxPublishResult.failure("stale", "ignored"), true, 0)).isFalse();
        assertThat(store.finish(recovered, OutboxPublishResult.success(), false, 0)).isTrue();
        assertThat(jdbc.queryForObject("select status from outbox_events where id = ?",
                String.class, recovered.id())).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("select count(*) from settlements where source_outbox_id = ?",
                Long.class, recovered.id())).isOne();
        System.out.println("Recovered lease: outbox=PUBLISHED, stale worker rejected, settlement rows=1");
    }

    @Test
    void auditFailureRollsBackSettlementCompletionAndAllowsLeaseRecovery() {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand("ROLLBACK", "Rollback", "UTC")).id();
        long storeId = merchants.registerStore(new StoreRegistrationCommand(merchant, "STORE", "Store")).id();
        jdbc.update("""
                insert into tenant_recovery_policies(merchant_id, version, max_retries, created_by)
                values (?, 1, 0, 'ops')
                """, merchant);
        prepareRequest(merchant, storeId);
        var first = store.claim().orElseThrow();
        var failure = OutboxPublishResult.failure("Timeout", "simulated");
        jdbc.execute("""
                alter table tenant_recovery_decisions add constraint test_reject_relay_audit
                check (actor_id <> 'system:settlement-relay')
                """);
        try {
            assertThatThrownBy(() -> store.finish(first, failure, false, 0))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForMap("select status, retry_count from outbox_events where id = ?", first.id()))
                    .containsEntry("status", "PROCESSING").containsEntry("retry_count", 0);
            assertThat(jdbc.queryForObject("select count(*) from tenant_recovery_decisions", Long.class)).isZero();
        } finally {
            jdbc.execute("alter table tenant_recovery_decisions drop constraint test_reject_relay_audit");
        }
        jdbc.update("update outbox_events set lease_until = current_timestamp where id = ?", first.id());
        var reclaimed = store.claim().orElseThrow();
        assertThat(reclaimed.id()).isEqualTo(first.id());
        assertThat(reclaimed.version()).isGreaterThan(first.version());
        assertThat(store.finish(first, failure, false, 0)).isFalse();
        assertThat(store.finish(reclaimed, failure, false, 0)).isTrue();
        assertThat(jdbc.queryForObject("select status from outbox_events where id = ?", String.class, first.id()))
                .isEqualTo("DEAD_LETTER");
        assertThat(jdbc.queryForList("select reason from tenant_recovery_decisions", String.class))
                .containsExactly("RETRIES_DISABLED");
    }

    @Test
    void settlementFailureUsesFrozenLimitAndAuditsOnlyCurrentWorker() {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand("LEASE", "Lease", "UTC")).id();
        long storeId = merchants.registerStore(new StoreRegistrationCommand(merchant, "STORE", "Store")).id();
        String policy = "insert into tenant_recovery_policies(merchant_id,version,max_retries,created_by) values(?,?,?,'ops')";
        jdbc.update(policy, merchant, 1, 1);
        prepareRequest(merchant, storeId);
        jdbc.update(policy, merchant, 2, 0);
        var failure = OutboxPublishResult.failure("Timeout", "simulated");
        var first = store.claim().orElseThrow();
        assertThat(store.finish(first, failure, false, 0)).isTrue();
        var retry = store.claim().orElseThrow();
        assertThat(store.finish(first, failure, false, 0)).isFalse();
        assertThat(store.finish(retry, failure, false, 0)).isTrue();
        assertThat(store.claim()).isEmpty();

        prepareRequest(merchant, storeId);
        assertThat(store.finish(store.claim().orElseThrow(), failure, false, 0)).isTrue();
        assertThat(store.claim()).isEmpty();
        jdbc.update(policy, merchant, 3, 5);
        prepareRequest(merchant, storeId);
        assertThat(store.finish(store.claim().orElseThrow(), failure, true, 0)).isTrue();
        assertThat(jdbc.queryForList("""
                select reason from tenant_recovery_decisions where actor_id = 'system:settlement-relay' order by id
                """, String.class)).containsExactly("RETRY_ALLOWED", "LIMIT_REACHED", "RETRIES_DISABLED",
                        "GLOBAL_LIMIT_REACHED");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where status = 'DEAD_LETTER'",
                Long.class)).isEqualTo(3L);
    }

    @Test
    void brokerFailureDefersClaimAndEventuallyDeadLetters() {
        prepareRequest();
        var first = store.claim().orElseThrow();
        var failure = OutboxPublishResult.failure("Timeout", "simulated");
        assertThat(store.finish(first, failure, false, 60000)).isTrue();
        assertThat(store.claim()).isEmpty();

        jdbc.update("update outbox_events set next_attempt_at = current_timestamp where id = ?", first.id());
        var retry = store.claim().orElseThrow();
        assertThat(retry.retryCount()).isOne();
        assertThat(store.finish(retry, failure, true, 0)).isTrue();
        assertThat(store.claim()).isEmpty();
        assertThat(jdbc.queryForObject("select status from outbox_events where id = ?",
                String.class, retry.id())).isEqualTo("DEAD_LETTER");
    }

    @Test
    void requeuesOnlyOneMatchingDeadLetterVersionAndPreservesSettlementIdempotency() throws Exception {
        var event = prepareRequest();
        var first = store.claim().orElseThrow();
        var failure = OutboxPublishResult.failure("Timeout", "simulated");
        assertThat(recovery.requeue(event.merchantId(), first.id(), first.version())).isFalse();
        settlements.request(event.merchantId(), event.orderId());
        assertThat(store.finish(first, failure, true, 0)).isTrue();

        assertThat(recovery.requeue(event.merchantId() + 1, first.id(), first.version())).isFalse();
        assertThat(recovery.requeue(event.merchantId(), first.id(), first.version() - 1)).isFalse();
        var start = new CompletableFuture<Void>();
        var requeueA = start.thenApplyAsync(ignored ->
                recovery.requeue(event.merchantId(), first.id(), first.version()));
        var requeueB = start.thenApplyAsync(ignored ->
                recovery.requeue(event.merchantId(), first.id(), first.version()));
        start.complete(null);
        assertThat(Stream.of(requeueA.get(10, TimeUnit.SECONDS), requeueB.get(10, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(true, false);

        var replay = store.claim().orElseThrow();
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(replay.retryCount()).isZero();
        assertThat(replay.version()).isGreaterThan(first.version());
        assertThat(store.finish(first, OutboxPublishResult.success(), false, 0)).isFalse();

        assertThat(store.finish(replay, failure, true, 0)).isTrue();
        assertThat(recovery.requeue(event.merchantId(), first.id(), first.version())).isFalse();
        assertThat(recovery.requeue(event.merchantId(), replay.id(), replay.version())).isTrue();
        var finalAttempt = store.claim().orElseThrow();
        settlements.request(event.merchantId(), event.orderId());
        assertThat(store.finish(finalAttempt, OutboxPublishResult.success(), false, 0)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from settlements where source_outbox_id = ?",
                Long.class, finalAttempt.id())).isOne();
    }

    @Test
    void operatorRequeueRequiresWriteAndAuditsExactlyOnce() throws Exception {
        var event = prepareRequest();
        var delivery = store.claim().orElseThrow();
        assertThat(store.finish(delivery, OutboxPublishResult.failure("Timeout", "simulated"), true, 0)).isTrue();
        memberships.saveAndFlush(new MerchantMembership(event.merchantId(), "viewer", MembershipRole.VIEWER));
        var operator = memberships.saveAndFlush(
                new MerchantMembership(event.merchantId(), "operator", MembershipRole.OPERATOR));
        long otherMerchant = merchants.registerMerchant(new MerchantRegistrationCommand("OTHER", "Other", "UTC")).id();
        memberships.saveAndFlush(new MerchantMembership(otherMerchant, "operator", MembershipRole.OPERATOR));

        assertThatThrownBy(() -> operatorRecovery.requeue(event.merchantId(), "viewer",
                delivery.id(), delivery.version())).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(operatorRecovery.requeue(otherMerchant, "operator", delivery.id(), delivery.version())).isFalse();
        assertThat(store.claim()).isEmpty();
        assertThat(requeueAudits(event)).isEmpty();

        var start = new CompletableFuture<Void>();
        var first = start.thenApplyAsync(ignored -> operatorRecovery.requeue(
                event.merchantId(), "operator", delivery.id(), delivery.version()));
        var second = start.thenApplyAsync(ignored -> operatorRecovery.requeue(
                event.merchantId(), "operator", delivery.id(), delivery.version()));
        start.complete(null);
        assertThat(Stream.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(true, false);
        assertThat(requeueAudits(event)).containsExactly("outboxId=%d deadLetterVersion=%d actorId=operator"
                .formatted(delivery.id(), delivery.version()));

        var next = store.claim().orElseThrow();
        assertThat(store.finish(next, OutboxPublishResult.failure("Timeout", "simulated"), true, 0)).isTrue();
        operator.revoke();
        memberships.saveAndFlush(operator);
        assertThatThrownBy(() -> operatorRecovery.requeue(event.merchantId(), "operator",
                next.id(), next.version())).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(store.claim()).isEmpty();
    }

    @Test
    void listsOnlyAuthorizedMerchantSettlementDeadLettersAndUsesOutboxIdCursor() {
        long merchantId = merchants.registerMerchant(new MerchantRegistrationCommand("LEAD", "Lead", "UTC")).id();
        long storeId = merchants.registerStore(new StoreRegistrationCommand(merchantId, "STORE", "Store")).id();
        var viewer = memberships.saveAndFlush(new MerchantMembership(merchantId, "viewer", MembershipRole.VIEWER));
        memberships.saveAndFlush(new MerchantMembership(merchantId, "operator", MembershipRole.OPERATOR));

        var event = prepareRequest(merchantId, storeId);
        var first = store.claim().orElseThrow();
        var failure = OutboxPublishResult.failure("Timeout", "simulated");
        assertThat(store.finish(first, failure, true, 0)).isTrue();
        prepareRequest(merchantId, storeId);
        var second = store.claim().orElseThrow();
        assertThat(store.finish(second, failure, true, 0)).isTrue();

        var foreignEvent = prepareRequest();
        memberships.saveAndFlush(new MerchantMembership(foreignEvent.merchantId(), "foreign", MembershipRole.OPERATOR));
        var foreign = store.claim().orElseThrow();
        assertThat(store.finish(foreign, failure, true, 0)).isTrue();
        prepareRequest(merchantId, storeId); // READY is outside the DLQ.

        jdbc.update("""
                insert into outbox_events
                    (ownership_mode, merchant_id, order_id, topic, event_type, payload, status, created_at, updated_at)
                values ('TENANT', ?, ?, ?, 'OTHER_EVENT', '{}', 'DEAD_LETTER', current_timestamp, current_timestamp)
                """, merchantId, event.orderId(), TenantSettlementEvent.TOPIC);
        long legacyOrderId = Objects.requireNonNull(jdbc.queryForObject("""
                insert into orders (customer_id, total_amount, currency, status, created_at, updated_at)
                values ('fixture', 10, 'KRW', 'PAID', current_timestamp, current_timestamp)
                returning id
                """, Long.class));
        jdbc.update("""
                insert into outbox_events (order_id, topic, event_type, payload, status, created_at, updated_at)
                values (?, ?, 'TENANT_SETTLEMENT_REQUESTED', '{}', 'DEAD_LETTER', current_timestamp, current_timestamp)
                """, legacyOrderId, TenantSettlementEvent.TOPIC);

        var firstResult = new DeadLetter(first.id(), first.version(), "Timeout");
        var secondResult = new DeadLetter(second.id(), second.version(), "Timeout");
        assertThat(operatorDeadLetters.list(merchantId, "viewer", 0)).containsExactly(firstResult, secondResult);
        assertThat(operatorDeadLetters.list(merchantId, "operator", first.id())).containsExactly(secondResult);
        assertThat(operatorDeadLetters.list(merchantId, "operator", second.id())).isEmpty();
        assertThatThrownBy(() -> operatorDeadLetters.list(merchantId, "foreign", 0))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.FORBIDDEN);

        viewer.revoke();
        memberships.saveAndFlush(viewer);
        assertThatThrownBy(() -> operatorDeadLetters.list(merchantId, "viewer", 0))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.FORBIDDEN);

        assertThat(operatorRecovery.requeue(merchantId, "operator", firstResult.outboxId(), firstResult.version()))
                .isTrue();
        assertThat(operatorDeadLetters.list(merchantId, "operator", 0)).containsExactly(secondResult);
    }

    @Test
    void auditWriteFailureRollsBackTheRequeue() {
        var event = prepareRequest();
        var delivery = store.claim().orElseThrow();
        assertThat(store.finish(delivery, OutboxPublishResult.failure("Timeout", "simulated"), true, 0)).isTrue();
        memberships.saveAndFlush(new MerchantMembership(event.merchantId(), "operator", MembershipRole.OPERATOR));

        jdbc.execute("""
                alter table audit_logs add constraint test_reject_settlement_requeue
                check (action <> 'TENANT_SETTLEMENT_REQUEUED')
                """);
        try {
            assertThatThrownBy(() -> operatorRecovery.requeue(event.merchantId(), "operator",
                    delivery.id(), delivery.version())).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(store.claim()).isEmpty();
            assertThat(requeueAudits(event)).isEmpty();
        } finally {
            jdbc.execute("alter table audit_logs drop constraint test_reject_settlement_requeue");
        }
        assertThat(operatorRecovery.requeue(event.merchantId(), "operator", delivery.id(), delivery.version())).isTrue();
    }

    private List<String> requeueAudits(TenantSettlementEvent event) {
        return jdbc.queryForList("""
                select detail from audit_logs
                where ownership_mode = 'TENANT' and merchant_id = ? and order_id = ?
                  and action = 'TENANT_SETTLEMENT_REQUEUED'
                """, String.class, event.merchantId(), event.orderId());
    }

    @Test
    void concurrentSettlementRequestsCreateOneIntent() throws Exception {
        var event = prepareRequest();
        var start = new CompletableFuture<Void>();
        var first = start.thenRunAsync(() -> settlements.request(event.merchantId(), event.orderId()));
        var second = start.thenRunAsync(() -> settlements.request(event.merchantId(), event.orderId()));
        start.complete(null);
        CompletableFuture.allOf(first, second).get(10, TimeUnit.SECONDS);

        assertThat(jdbc.queryForObject("select count(*) from settlements", Long.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from notification_events", Long.class)).isOne();

        long settlementId = Objects.requireNonNull(jdbc.queryForObject("select id from settlements", Long.class));
        var other = merchants.registerMerchant(new MerchantRegistrationCommand("OTHER", "Other", "UTC"));
        long otherStore = merchants.registerStore(new StoreRegistrationCommand(other.id(), "STORE", "Store")).id();
        long otherOrder = orders.create(other.id(), new CreateTenantOrderCommand(
                otherStore, "fixture", BigDecimal.TEN, "KRW")).orderId();
        assertThatThrownBy(() -> jdbc.update("""
                insert into notification_events (ownership_mode, merchant_id, order_id, source_settlement_id,
                    event_type, template_key, status, created_at, updated_at)
                values ('TENANT', ?, ?, ?, 'SETTLEMENT_REQUESTED', 'tenant.settlement-requested.v1',
                    'READY', current_timestamp, current_timestamp)
                """, other.id(), otherOrder, settlementId)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void failedIntentInsertRollsBackSettlementAndCanBeRetried() {
        var event = prepareRequest();
        jdbc.execute("""
                alter table notification_events add constraint test_reject_settlement_intent
                check (source_settlement_id is null)
                """);
        try {
            assertThatThrownBy(() -> settlements.request(event.merchantId(), event.orderId()))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForObject("select count(*) from settlements", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from notification_events", Long.class)).isZero();
        } finally {
            jdbc.execute("alter table notification_events drop constraint test_reject_settlement_intent");
        }

        settlements.request(event.merchantId(), event.orderId());
        assertThat(jdbc.queryForObject("select count(*) from settlements", Long.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from notification_events", Long.class)).isOne();
    }

    @Test
    void replayOfExistingSettlementDoesNotCreateHistoricalIntent() {
        var event = prepareRequest();
        jdbc.update("""
                insert into settlements (ownership_mode, merchant_id, order_id, source_outbox_id,
                    status, created_at, updated_at)
                select 'TENANT', merchant_id, order_id, id, 'REQUESTED', current_timestamp, current_timestamp
                from outbox_events where merchant_id = ? and order_id = ?
                """, event.merchantId(), event.orderId());

        settlements.request(event.merchantId(), event.orderId());

        assertThat(jdbc.queryForObject("select count(*) from settlements", Long.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from notification_events", Long.class)).isZero();
    }

    private TenantSettlementEvent prepareRequest() {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand("LEASE", "Lease", "UTC")).id();
        long storeId = merchants.registerStore(new StoreRegistrationCommand(merchant, "STORE", "Store")).id();
        return prepareRequest(merchant, storeId);
    }

    private TenantSettlementEvent prepareRequest(long merchant, long storeId) {
        long order = orders.create(merchant, new CreateTenantOrderCommand(storeId, "fixture",
                BigDecimal.TEN, "KRW")).orderId();
        return Objects.requireNonNull(transactions.execute(tx -> {
            jdbc.update("update orders set status = 'PAID' where merchant_id = ? and id = ?", merchant, order);
            var event = new TenantSettlementEvent(merchant, order);
            outbox.append(event);
            return event;
        }));
    }
}
