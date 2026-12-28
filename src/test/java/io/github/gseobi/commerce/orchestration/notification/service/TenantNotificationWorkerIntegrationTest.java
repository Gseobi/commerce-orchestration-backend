package io.github.gseobi.commerce.orchestration.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationQuietHours;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationRecipientBindings;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationTransport;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationTransport.Delivery;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationTransport.Outcome;
import io.github.gseobi.commerce.orchestration.notification.entity.NotificationEventStatus;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementOutbox;
import io.github.gseobi.commerce.orchestration.settlement.api.TenantSettlementRequests;
import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest
class TenantNotificationWorkerIntegrationTest extends TestcontainersIntegrationSupport {

    private static final UUID RECIPIENT = UUID.fromString("7f44a06b-e5f8-4f56-ac65-b99f636ec662");

    @Autowired private TenantNotificationWorker worker;
    @Autowired private TenantNotificationQuietHours quietHours;
    @Autowired private TenantNotificationRecipientBindings recipients;
    @Autowired private TenantNotificationDeliveryStore store;
    @Autowired private TenantSettlementOutbox outbox;
    @Autowired private TenantSettlementRequests settlements;
    @Autowired private MerchantApplication merchants;
    @Autowired private TenantOrderCommands orders;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ApplicationContext context;

    @Test
    void concurrentWorkersDispatchOnceAndDoNotChangeOrderOrSettlement() throws Exception {
        var event = prepareIntent();
        jdbc.update("""
                insert into notification_events (ownership_mode, merchant_id, order_id, status, created_at, updated_at)
                values ('TENANT', ?, ?, 'READY', current_timestamp, current_timestamp)
                """, event.merchantId(), event.orderId());

        jdbc.update("""
                with legacy_order as (
                    insert into orders (customer_id, total_amount, currency, status, created_at, updated_at)
                    values ('fixture', 10, 'KRW', 'PAID', current_timestamp, current_timestamp)
                    returning id
                )
                insert into notification_events (order_id, status, created_at, updated_at)
                select id, 'READY', current_timestamp, current_timestamp from legacy_order
                """);

        var dispatched = new CompletableFuture<Delivery>();
        var finish = new CompletableFuture<Outcome>();
        var first = CompletableFuture.supplyAsync(() -> worker.processNext(request -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            dispatched.complete(request);
            return finish.orTimeout(10, TimeUnit.SECONDS).join();
        }));

        try {
            var request = dispatched.get(10, TimeUnit.SECONDS);
            assertThat(request.merchantId()).isEqualTo(event.merchantId());
            assertThat(request.orderId()).isEqualTo(event.orderId());
            assertThat(request.templateKey()).isEqualTo("tenant.settlement-requested.v1");
            assertThat(request.recipientReference()).isEqualTo(RECIPIENT);
            assertThat(pinnedRecipient()).isEqualTo(RECIPIENT);
            assertThat(worker.processNext(unexpectedDispatch())).isFalse();
            assertThat(intentStatus()).isEqualTo("PROCESSING");
        } finally {
            finish.complete(Outcome.ACCEPTED);
        }

        assertThat(first.get(10, TimeUnit.SECONDS)).isTrue();
        assertThat(intentStatus()).isEqualTo("SENT");
        assertThat(jdbc.queryForObject("select status from orders where id = ?", String.class, event.orderId()))
                .isEqualTo("PAID");
        assertThat(jdbc.queryForObject("select status from settlements", String.class)).isEqualTo("REQUESTED");
        assertThat(jdbc.queryForList("""
                select status from notification_events where source_settlement_id is null
                """, String.class)).containsExactly("READY", "READY");
        assertThat(context.getBeansOfType(TenantNotificationScheduler.class)).isEmpty();
        assertThat(context.getBeansOfType(TenantNotificationTransport.class)).isEmpty();
    }

    @Test
    void confirmsNonAcceptanceBeforeRetryAndStopsAtAttemptLimit() {
        prepareIntent();
        List<String> keys = new ArrayList<>();
        TenantNotificationTransport fake = request -> {
            assertThat(request.recipientReference()).isEqualTo(RECIPIENT);
            keys.add(request.requestKey());
            return Outcome.RETRYABLE_NOT_ACCEPTED;
        };

        assertThat(worker.processNext(fake)).isTrue();
        assertThat(intentStatus()).isEqualTo("RETRY_SCHEDULED");
        assertThat(jdbc.queryForObject("""
                select next_attempt_at > current_timestamp from notification_events
                """, Boolean.class)).isTrue();
        assertThat(worker.processNext(unexpectedDispatch())).isFalse();

        makeRetryDue();
        assertThat(worker.processNext(fake)).isTrue();
        assertThat(intentStatus()).isEqualTo("RETRY_SCHEDULED");

        makeRetryDue();
        assertThat(worker.processNext(fake)).isTrue();
        assertThat(intentStatus()).isEqualTo("MANUAL_INTERVENTION_REQUIRED");
        assertThat(failureCode()).isEqualTo("DELIVERY_RETRY_EXHAUSTED");
        assertThat(jdbc.queryForObject("select retry_count from notification_events", Integer.class)).isEqualTo(3);
        assertThat(keys).hasSize(3).containsOnly(keys.getFirst());
        assertThat(worker.processNext(unexpectedDispatch())).isFalse();
    }

    @Test
    void expiredClaimIsMovedToManualReviewAndCannotCompleteOrResend() {
        prepareIntent();
        var claimed = store.claimNext().orElseThrow();
        jdbc.update("update notification_events set lease_until = current_timestamp where id = ?",
                claimed.request().notificationId());

        assertThat(store.checkDispatch(claimed)).isEqualTo(TenantNotificationDeliveryStore.DispatchCheck.INACTIVE);
        assertThat(store.complete(claimed, NotificationEventStatus.SENT, null, 0, null)).isFalse();
        assertThat(store.expireClaims(20)).isOne();
        assertThat(store.complete(claimed, NotificationEventStatus.SENT, null, 0, null)).isFalse();
        assertThat(worker.processNext(unexpectedDispatch())).isFalse();
        assertThat(intentStatus()).isEqualTo("MANUAL_INTERVENTION_REQUIRED");
        assertThat(failureCode()).isEqualTo("DELIVERY_LEASE_EXPIRED");
    }

    @Test
    void transportExceptionIsUnknownAndDoesNotExposeRawFailure() {
        prepareIntent();
        assertThat(worker.processNext(request -> {
            throw new IllegalStateException("unclassified adapter response body");
        })).isTrue();
        assertThat(intentStatus()).isEqualTo("MANUAL_INTERVENTION_REQUIRED");
        assertThat(failureCode()).isEqualTo("DELIVERY_OUTCOME_UNKNOWN");
        assertThat(jdbc.queryForObject("select failure_reason from notification_events", String.class)).isNull();
        assertThat(worker.processNext(unexpectedDispatch())).isFalse();
    }

    @Test
    void ignoresAnotherMerchantBindingWhenRecipientIsMissing() {
        prepareIntentWithoutRecipient();
        long otherMerchant = merchants.registerMerchant(new MerchantRegistrationCommand("OTHER", "Other", "UTC")).id();
        assertThat(recipients.bind(otherMerchant, RECIPIENT)).isTrue();

        assertThat(worker.processNext(unexpectedDispatch())).isTrue();
        assertThat(intentStatus()).isEqualTo("MANUAL_INTERVENTION_REQUIRED");
        assertThat(failureCode()).isEqualTo("DELIVERY_RECIPIENT_MISSING");
        assertThat(pinnedRecipient()).isNull();
    }

    @Test
    void localTimeWindowIncludesStartExcludesEndAndSpansMidnight() {
        assertThat(quietAt("2026-01-10T12:59:59Z", "Asia/Seoul", "22:00", "07:00")).isFalse();
        assertThat(quietAt("2026-01-10T13:00:00Z", "Asia/Seoul", "22:00", "07:00")).isTrue();
        assertThat(quietAt("2026-01-10T15:00:00Z", "Asia/Seoul", "22:00", "07:00")).isTrue();
        assertThat(quietAt("2026-01-10T22:00:00Z", "Asia/Seoul", "22:00", "07:00")).isFalse();
        assertThat(quietAt("2026-01-10T13:00:00Z", "UTC", "22:00", "07:00")).isFalse();
        // The repeated local 01:30 occurs twice on the New York autumn transition.
        assertThat(quietAt("2026-11-01T05:30:00Z", "America/New_York", "01:00", "02:00")).isTrue();
        assertThat(quietAt("2026-11-01T06:30:00Z", "America/New_York", "01:00", "02:00")).isTrue();
    }

    private boolean quietAt(String instant, String zone, String start, String end) {
        return jdbc.queryForObject("select tenant_notification_quiet_at(?::timestamptz, ?, ?::time, ?::time)",
                Boolean.class, instant, zone, start, end);
    }

    private void pauseNow(long merchant) {
        var now = jdbc.queryForObject("select (statement_timestamp() at time zone 'UTC')::time",
                (rs, row) -> rs.getObject(1, LocalTime.class)).truncatedTo(ChronoUnit.MINUTES);
        quietHours.configure(merchant, now.minusHours(1), now.plusHours(1));
    }

    @Test
    void pausedMerchantDoesNotBlockUnrestrictedMerchantOrConsumeAttempts() {
        var event = prepareIntent();
        long merchant = event.merchantId();
        assertThatThrownBy(() -> quietHours.configure(merchant, LocalTime.NOON, LocalTime.NOON))
                .isInstanceOf(IllegalArgumentException.class);
        pauseNow(merchant);
        assertThat(worker.processNext(unexpectedDispatch())).isFalse();
        assertThat(intentStatus()).isEqualTo("READY");
        assertThat(pinnedRecipient()).isNull();
        var other = prepareIntentWithoutRecipient("OTHER");
        assertThat(recipients.bind(other.merchantId(), UUID.randomUUID())).isTrue();
        assertThat(worker.processNext(request -> {
            assertThat(request.merchantId()).isEqualTo(other.merchantId());
            return Outcome.ACCEPTED;
        })).isTrue();
        quietHours.disable(merchant);
        assertThat(worker.processNext(request -> {
            assertThat(request.merchantId()).isEqualTo(merchant);
            return Outcome.ACCEPTED;
        })).isTrue();
    }

    @Test
    void quietHoursStartingAfterClaimAreCheckedBeforeDispatch() {
        var event = prepareIntent();
        var claim = store.claimNext().orElseThrow();
        pauseNow(event.merchantId());
        assertThat(store.checkDispatch(claim)).isEqualTo(TenantNotificationDeliveryStore.DispatchCheck.PAUSED);
    }

    @Test
    void retryAfterRevocationDoesNotRouteToTheReplacement() {
        var event = prepareIntent();
        assertThat(worker.processNext(request -> {
            assertThat(request.recipientReference()).isEqualTo(RECIPIENT);
            return Outcome.RETRYABLE_NOT_ACCEPTED;
        })).isTrue();
        assertThat(pinnedRecipient()).isEqualTo(RECIPIENT);

        pauseNow(event.merchantId());
        assertThat(recipients.revoke(event.merchantId(), RECIPIENT)).isTrue();
        assertThat(recipients.bind(event.merchantId(), UUID.randomUUID())).isTrue();
        makeRetryDue();
        assertThat(worker.processNext(unexpectedDispatch())).isFalse();
        assertThat(intentStatus()).isEqualTo("RETRY_SCHEDULED");
        assertThat(jdbc.queryForObject("select retry_count from notification_events", Integer.class)).isOne();
        assertThat(pinnedRecipient()).isEqualTo(RECIPIENT);
        quietHours.disable(event.merchantId());

        assertThat(worker.processNext(unexpectedDispatch())).isTrue();
        assertThat(intentStatus()).isEqualTo("MANUAL_INTERVENTION_REQUIRED");
        assertThat(failureCode()).isEqualTo("DELIVERY_RECIPIENT_INACTIVE");
        assertThat(pinnedRecipient()).isEqualTo(RECIPIENT);
    }

    @Test
    void suspendedMerchantDoesNotDispatchAnActiveRecipient() {
        var event = prepareIntent();
        jdbc.update("update merchants set status = 'SUSPENDED' where id = ?", event.merchantId());

        assertThat(worker.processNext(unexpectedDispatch())).isTrue();
        assertThat(intentStatus()).isEqualTo("MANUAL_INTERVENTION_REQUIRED");
        assertThat(failureCode()).isEqualTo("DELIVERY_RECIPIENT_INACTIVE");
        assertThat(pinnedRecipient()).isEqualTo(RECIPIENT);
    }

    @Test
    void unpinnedRetryFromBeforeMigrationGoesToManualReview() {
        prepareIntent();
        jdbc.update("""
                update notification_events
                set status = 'RETRY_SCHEDULED', retry_count = 1, next_attempt_at = current_timestamp
                """);

        assertThat(worker.processNext(unexpectedDispatch())).isTrue();
        assertThat(intentStatus()).isEqualTo("MANUAL_INTERVENTION_REQUIRED");
        assertThat(failureCode()).isEqualTo("DELIVERY_RECIPIENT_MISSING");
        assertThat(pinnedRecipient()).isNull();
    }

    private TenantSettlementEvent prepareIntent() {
        var event = prepareIntentWithoutRecipient();
        assertThat(recipients.bind(event.merchantId(), RECIPIENT)).isTrue();
        return event;
    }

    private TenantSettlementEvent prepareIntentWithoutRecipient() {
        return prepareIntentWithoutRecipient("DELIVERY");
    }

    private TenantSettlementEvent prepareIntentWithoutRecipient(String code) {
        long merchantId = merchants.registerMerchant(new MerchantRegistrationCommand(code, "Delivery", "UTC")).id();
        long storeId = merchants.registerStore(new StoreRegistrationCommand(merchantId, "STORE", "Store")).id();
        long orderId = orders.create(merchantId, new CreateTenantOrderCommand(storeId, "fixture",
                BigDecimal.TEN, "KRW")).orderId();
        var event = new TenantSettlementEvent(merchantId, orderId);
        transactions.executeWithoutResult(tx -> {
            jdbc.update("update orders set status = 'PAID' where merchant_id = ? and id = ?", merchantId, orderId);
            outbox.append(event);
        });
        settlements.request(merchantId, orderId);
        return event;
    }

    private void makeRetryDue() {
        jdbc.update("update notification_events set next_attempt_at = current_timestamp");
    }

    private String intentStatus() {
        return jdbc.queryForObject("""
                select status from notification_events where source_settlement_id is not null
                """, String.class);
    }

    private String failureCode() {
        return jdbc.queryForObject("""
                select failure_code from notification_events where source_settlement_id is not null
                """, String.class);
    }

    private UUID pinnedRecipient() {
        return jdbc.queryForObject("""
                select recipient_reference from notification_events where source_settlement_id is not null
                """, UUID.class);
    }

    private TenantNotificationTransport unexpectedDispatch() {
        return request -> {
            throw new AssertionError("No notification should be dispatched");
        };
    }
}
