package io.github.gseobi.commerce.orchestration.outbox.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishResult;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementOutbox;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementRecovery;
import io.github.gseobi.commerce.orchestration.settlement.api.TenantSettlementRequests;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
    @Autowired private TenantSettlementRequests settlements;
    @Autowired private MerchantApplication merchants;
    @Autowired private TenantOrderCommands orders;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;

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

    private TenantSettlementEvent prepareRequest() {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand("LEASE", "Lease", "UTC")).id();
        long storeId = merchants.registerStore(new StoreRegistrationCommand(merchant, "STORE", "Store")).id();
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
