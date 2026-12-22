package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive;

import io.github.gseobi.commerce.orchestration.payment.client.PaymentProviderClient;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.github.gseobi.commerce.orchestration.order.api.OrderFacade;
import io.github.gseobi.commerce.orchestration.order.api.OrderFlowResponse;
import io.github.gseobi.commerce.orchestration.order.dto.request.CreateOrderRequest;
import io.github.gseobi.commerce.orchestration.order.dto.response.OrderResponse;
import io.github.gseobi.commerce.orchestration.outbox.service.OutboxPublisherService;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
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

    // Bypass the provider's normal RuntimeException mapping to model a worker that never finalizes.
    private static final class WorkerStopped extends Error {}

    private java.util.List<String> reviewReasons(long id) {
        return jdbc.queryForList("select review_reason from legacy_payment_review_candidates where order_id = ?",
                String.class, id);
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
