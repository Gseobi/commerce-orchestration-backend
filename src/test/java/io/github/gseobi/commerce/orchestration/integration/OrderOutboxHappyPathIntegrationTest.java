package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive;

import io.github.gseobi.commerce.orchestration.payment.client.MockPaymentProviderClient;
import io.github.gseobi.commerce.orchestration.payment.client.PaymentProviderResult;
import org.springframework.test.context.TestContextManager;
import org.junit.jupiter.api.io.TempDir;
import io.github.gseobi.commerce.orchestration.payment.client.PaymentProviderClient;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.github.gseobi.commerce.orchestration.admin.api.LegacyPaymentReviews;
import io.github.gseobi.commerce.orchestration.admin.api.LegacyPaymentReviews.Finding;
import io.github.gseobi.commerce.orchestration.admin.api.LegacyPaymentReviews.Reason;
import io.github.gseobi.commerce.orchestration.admin.api.LegacyPaymentReviews.Result;
import io.github.gseobi.commerce.orchestration.admin.api.LegacyPaymentReviews.Review;
import io.github.gseobi.commerce.orchestration.order.api.OrderFacade;
import io.github.gseobi.commerce.orchestration.order.api.OrderFlowResponse;
import io.github.gseobi.commerce.orchestration.order.dto.request.CreateOrderRequest;
import io.github.gseobi.commerce.orchestration.order.dto.response.OrderResponse;
import io.github.gseobi.commerce.orchestration.outbox.service.OutboxPublisherService;
import java.math.BigDecimal;
import java.io.File;
import java.io.IOException;
import java.net.URLClassLoader;
import java.util.StringJoiner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest
class OrderOutboxHappyPathIntegrationTest extends TestcontainersIntegrationSupport {

    @Autowired
    private OrderFacade orderFacade;

    @Autowired
    private OutboxPublisherService outboxPublisherService;

    @MockitoSpyBean
    private PaymentProviderClient provider;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired
    private LegacyPaymentReviews reviews;

    @Test
    void concurrentReviewsAppendOneObservationWithoutClosingOrResending() throws Exception {
        var operator = UUID.randomUUID();
        var since = LocalDateTime.now().minusDays(1).withNano(0);
        var review = pendingReview(since);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> reviews.recordReview(operator, review));
            var second = workers.submit(() -> reviews.recordReview(operator, review));
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(Result.RECORDED, Result.REPLAYED);
        }
        assertThatThrownBy(() -> reviews.recordReview(UUID.randomUUID(), review))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForList("select evidence_id from legacy_payment_reviews", UUID.class))
                .containsExactly(review.evidenceId());
        assertThatThrownBy(() -> jdbc.update("delete from legacy_payment_reviews"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(reviewReasons(review.orderId())).containsExactly("APPROVAL_IN_FLIGHT");
        assertThat(orderFacade.orchestrate(review.orderId()).orderStatus()).isEqualTo("PAYMENT_PENDING");
        verify(provider, org.mockito.Mockito.never()).approve(any(), any(), any());
        verify(provider, org.mockito.Mockito.never()).cancel(any(), any());
        assertThat(orderFacade.getOrderFlow(review.orderId()).outboxEvents()).isEmpty();
    }

    @Test
    void freshChangedAndMismatchedCandidatesAreRejected() {
        var operator = UUID.randomUUID();
        var fresh = pendingReview(LocalDateTime.now().withNano(0));
        assertThat(reviews.recordReview(operator, fresh)).isEqualTo(Result.NOT_ELIGIBLE);
        var old = pendingReview(LocalDateTime.now().minusDays(1).withNano(0));
        var incorrect = new Review(old.requestId(), old.orderId(), old.stateSince(), old.reason(),
                BigDecimal.ONE, old.currency(), old.evidenceId(), old.finding());
        assertThat(reviews.recordReview(operator, incorrect)).isEqualTo(Result.NOT_ELIGIBLE);
        jdbc.update("update orders set updated_at = updated_at + interval '1 second' where id = ?", old.orderId());
        assertThat(reviews.recordReview(operator, old)).isEqualTo(Result.NOT_ELIGIBLE);
        assertThat(jdbc.queryForObject("select count(*) from legacy_payment_reviews", Long.class)).isZero();
    }

    private Review pendingReview(LocalDateTime since) {
        long id = jdbc.queryForObject("""
                insert into orders (customer_id, total_amount, currency, status, created_at, updated_at)
                values ('review', 10, 'KRW', 'PAYMENT_PENDING', ?, ?) returning id
                """, Long.class, since, since);
        return new Review(UUID.randomUUID(), id, since, Reason.APPROVAL_IN_FLIGHT, BigDecimal.TEN,
                "KRW", UUID.randomUUID(), Finding.INCONCLUSIVE);
    }

    // Bypass the provider's normal RuntimeException mapping to model a worker that never finalizes.
    private static final class WorkerStopped extends Error {}

    private java.util.List<String> reviewReasons(long id) {
        return jdbc.queryForList("select review_reason from legacy_payment_review_candidates where order_id = ?",
                String.class, id);
    }

    @Test
    void reviewCanAdvancePastFiftyUnresolvedOrdersWithoutLosingTimestampTies() throws IOException {
        LocalDateTime cutoff = LocalDateTime.parse("2026-01-01T00:00:00");
        jdbc.update("""
                insert into orders (customer_id, total_amount, currency, status, created_at, updated_at)
                select 'review', 10, 'KRW', 'PAYMENT_PENDING', timestamp '2025-12-01',
                       case when n = 1 then timestamp '2025-12-31 23:59:59.123457'
                            when n = 53 then timestamp '2026-01-01'
                            else timestamp '2025-12-31 23:59:59.123456' end
                from generate_series(1, 53) n order by n
                """);
        var first = reviewPage("legacy-payment-review.sql", cutoff);
        assertThat(first).hasSize(50);
        var last = first.getLast();
        var next = reviewPage("legacy-payment-review-next.sql", cutoff, last.since(), last.id());
        // ID 52 ties the cursor; ID 1 has a later timestamp but a smaller ID. ID 53 equals the cutoff.
        assertThat(next).extracting(ReviewCursor::id).containsExactly(52L, 1L);
        var end = next.getLast();
        assertThat(reviewPage("legacy-payment-review-next.sql", cutoff, end.since(), end.id())).isEmpty();
        assertThat(reviewPage("legacy-payment-review.sql", cutoff)).isEqualTo(first);
    }

    private record ReviewCursor(LocalDateTime since, long id) {}

    private List<ReviewCursor> reviewPage(String file, Object... parameters) throws IOException {
        String sql = Files.readString(Path.of("docs", "sql", file))
                .replace("$1", "?").replace("$2", "?").replace("$3", "?");
        return jdbc.query(sql, (rs, row) -> new ReviewCursor(
                rs.getObject("state_since", LocalDateTime.class), rs.getLong("order_id")), parameters);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void interruptedApprovalRequiresReconciliationWithoutResend(boolean afterProvider) {
        Long id = orderFacade.createOrder(new CreateOrderRequest(
                "review", BigDecimal.TEN, "KRW", "interrupted")).orderId();
        doAnswer(call -> {
            if (afterProvider) {
                call.callRealMethod();
            }
            throw new WorkerStopped();
        }).when(provider).approve(eq(id), any(), any());
        assertThatThrownBy(() -> orderFacade.orchestrate(id)).isInstanceOf(WorkerStopped.class);
        assertThat(reviewReasons(id)).containsExactly("APPROVAL_IN_FLIGHT");
        assertThat(orderFacade.orchestrate(id).orderStatus()).isEqualTo("PAYMENT_PENDING");
        verify(provider).approve(eq(id), any(), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void killedApprovalWorkerCannotTriggerResend(boolean afterProvider,
            @TempDir Path work) throws Exception {
        Long id = orderFacade.createOrder(new CreateOrderRequest(
                "review", BigDecimal.TEN, "KRW", "worker-stop")).orderId();
        var worker = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx256m", "-cp", workerClasspath(), LegacyApprovalWorker.class.getName(),
                id.toString(), Boolean.toString(afterProvider));
        var env = worker.environment();
        env.put("WORKER_TEST_DATABASE", POSTGRESQL_CONTAINER.getJdbcUrl());
        env.put("WORKER_TEST_USER", POSTGRESQL_CONTAINER.getUsername());
        env.put("WORKER_TEST_PASSWORD", POSTGRESQL_CONTAINER.getPassword());
        env.put("WORKER_TEST_KAFKA", KAFKA_CONTAINER.getBootstrapServers());
        Path log = work.resolve("worker.log");
        Process process = worker.redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertThat(process.waitFor(90, TimeUnit.SECONDS)).as("worker reached stop point").isTrue();
            assertThat(process.exitValue()).as("worker output: %s", Files.readString(log))
                    .isEqualTo(afterProvider ? LegacyApprovalWorker.AFTER_RESPONSE : LegacyApprovalWorker.AFTER_CLAIM);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        }

        assertThat(reviewReasons(id)).containsExactly("APPROVAL_IN_FLIGHT");
        assertThat(orderFacade.orchestrate(id).orderStatus()).isEqualTo("PAYMENT_PENDING");
        assertThat(reviewReasons(id)).containsExactly("APPROVAL_IN_FLIGHT");
        verify(provider, org.mockito.Mockito.never()).approve(any(), any(), any());
        assertThat(orderFacade.getOrderFlow(id).outboxEvents()).isEmpty();
    }

    // Gradle isolates the test runtime from its worker bootstrap classpath.
    private static String workerClasspath() throws Exception {
        if (LegacyApprovalWorker.class.getClassLoader() instanceof URLClassLoader loader) {
            var paths = new StringJoiner(File.pathSeparator);
            for (var url : loader.getURLs()) {
                paths.add(Path.of(url.toURI()).toString());
            }
            return paths.toString();
        }
        return System.getProperty("java.class.path");
    }

    @Test
    void interruptedCancellationRemainsVisibleAfterReplay() {
        Long id = orderFacade.createOrder(new CreateOrderRequest(
                "review", BigDecimal.TEN, "KRW", "FAIL_SETTLEMENT")).orderId();
        doAnswer(call -> {
            call.callRealMethod();
            throw new WorkerStopped();
        }).when(provider).cancel(eq(id), any());
        assertThatThrownBy(() -> orderFacade.orchestrate(id)).isInstanceOf(WorkerStopped.class);
        assertThat(orderFacade.orchestrate(id).orderStatus()).isEqualTo("FAILED");
        assertThat(reviewReasons(id)).containsExactly("CANCELLATION_UNKNOWN");
        verify(provider).cancel(eq(id), any());
    }

    @Test
    void duplicateSeesCommittedClaimWhileApprovalIsBlocked() throws Exception {
        Long id = orderFacade.createOrder(new CreateOrderRequest(
                "duplicate", BigDecimal.TEN, "KRW", "concurrent")).orderId();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            assertThat(isActualTransactionActive()).isFalse();
            entered.countDown();
            assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
            return call.callRealMethod();
        }).when(provider).approve(eq(id), any(), any());
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> orderFacade.orchestrate(id));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                var second = workers.submit(() -> orderFacade.orchestrate(id));
                assertThat(second.get(5, TimeUnit.SECONDS).orderStatus()).isEqualTo("PAYMENT_PENDING");
            } finally {
                release.countDown();
            }
            assertThat(first.get(10, TimeUnit.SECONDS).orderStatus()).isEqualTo("COMPLETED");
        }
        verify(provider).approve(eq(id), any(), any());
        assertThat(orderFacade.getOrderFlow(id).outboxEvents()).hasSize(2);
    }

    @Test
    void compensatingProviderCallRunsOutsideTransaction() {
        Long id = orderFacade.createOrder(new CreateOrderRequest(
                "compensation", BigDecimal.TEN, "KRW", "FAIL_SETTLEMENT")).orderId();
        doAnswer(call -> {
            assertThat(isActualTransactionActive()).isFalse();
            return call.callRealMethod();
        }).when(provider).cancel(eq(id), any());
        assertThat(orderFacade.orchestrate(id).orderStatus()).isEqualTo("CANCELLED");
        verify(provider).cancel(eq(id), any());
        assertThat(reviewReasons(id)).isEmpty();
    }

    @Test
    void lostApprovalResponseIsNotRetriedOnReplay() {
        Long id = orderFacade.createOrder(new CreateOrderRequest(
                "ambiguous", BigDecimal.TEN, "KRW", "lost-response")).orderId();
        doAnswer(call -> { throw new IllegalStateException("fixture"); })
                .when(provider).approve(eq(id), any(), any());
        assertThat(orderFacade.orchestrate(id).orderStatus()).isEqualTo("FAILED");
        assertThat(orderFacade.orchestrate(id).outboxEvents()).isEmpty();
        assertThat(reviewReasons(id)).containsExactly("APPROVAL_UNKNOWN");
        verify(provider).approve(eq(id), any(), any());
    }

    @Test
    void orchestrate_happyPath_publishesOutboxEventsToKafka() {
        OrderResponse order = orderFacade.createOrder(new CreateOrderRequest(
                "customer-integration",
                BigDecimal.valueOf(12000),
                "KRW",
                "integration-happy-path"
        ));

        OrderFlowResponse orchestrationResult = orderFacade.orchestrate(order.orderId());
        assertThat(orchestrationResult.orderStatus()).isEqualTo("COMPLETED");
        assertThat(orchestrationResult.outboxEvents()).hasSize(2);

        int publishedCount = outboxPublisherService.publishReadyEvents(10);
        assertThat(publishedCount).isEqualTo(2);

        OrderFlowResponse publishedFlow = orderFacade.getOrderFlow(order.orderId());
        assertThat(publishedFlow.outboxEvents())
                .extracting(OrderFlowResponse.OutboxResponse::status)
                .containsOnly("PUBLISHED");

        try (var consumer = createConsumer("outbox-happy-path")) {
            Set<String> topics = new HashSet<>();
            Set<String> payloads = new HashSet<>();
            consumer.subscribe(java.util.List.of(
                    "commerce.settlement.requested",
                    "commerce.notification.requested"
            ));

            org.awaitility.Awaitility.await()
                    .atMost(awaitTimeout())
                    .untilAsserted(() -> {
                        ConsumerRecords<String, String> records = consumer.poll(java.time.Duration.ofMillis(500));
                        for (ConsumerRecord<String, String> record : records) {
                            topics.add(record.topic());
                            payloads.add(record.value());
                        }

                        assertThat(topics).containsExactlyInAnyOrder(
                                "commerce.settlement.requested",
                                "commerce.notification.requested"
                        );
                        assertThat(payloads).allMatch(payload -> payload.contains("\"orderId\":" + order.orderId()));
                    });
        }
    }
}

/** Separate JVM using only the parent's test database and the synthetic approval adapter. */
@SpringBootTest(properties = {"spring.flyway.enabled=false", "app.payment.provider.mode=mock",
        "app.outbox.scheduler-enabled=false", "spring.datasource.url=${WORKER_TEST_DATABASE}",
        "spring.datasource.username=${WORKER_TEST_USER}", "spring.datasource.password=${WORKER_TEST_PASSWORD}",
        "spring.kafka.bootstrap-servers=${WORKER_TEST_KAFKA}"})
@ActiveProfiles("integration-test")
class LegacyApprovalWorker {
    static final int AFTER_CLAIM = 41;
    static final int AFTER_RESPONSE = 42;

    @Autowired
    private OrderFacade orders;

    @MockitoSpyBean
    private MockPaymentProviderClient mockProvider;

    public static void main(String[] args) throws Exception {
        Long id = Long.valueOf(args[0]);
        boolean afterProvider = Boolean.parseBoolean(args[1]);
        var worker = new LegacyApprovalWorker();
        new TestContextManager(LegacyApprovalWorker.class)
                .prepareTestInstance(worker);
        doAnswer(call -> {
            assertThat(isActualTransactionActive()).isFalse();
            if (afterProvider) {
                var response = (PaymentProviderResult) call.callRealMethod();
                assertThat(response.status().name()).isEqualTo("APPROVED");
            }
            // No finally blocks, transaction cleanup or Spring shutdown hooks may complete the order.
            Runtime.getRuntime().halt(afterProvider ? AFTER_RESPONSE : AFTER_CLAIM);
            throw new AssertionError("Worker survived forced termination");
        }).when(worker.mockProvider).approve(eq(id), any(), any());
        worker.orders.orchestrate(id);
        throw new AssertionError("Did not reach the requested approval boundary");
    }
}
