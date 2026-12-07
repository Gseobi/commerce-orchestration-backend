package io.github.gseobi.commerce.orchestration.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.admin.api.TenantNotificationManualReviewApplication;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.entity.MerchantMembership;
import io.github.gseobi.commerce.orchestration.merchant.entity.MembershipRole;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantMembershipRepository;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationManualReviewQuery.ManualReview;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest
class TenantNotificationManualReviewIntegrationTest extends TestcontainersIntegrationSupport {

    private static final String MANUAL = "MANUAL_INTERVENTION_REQUIRED";
    private static final String UNKNOWN = "DELIVERY_OUTCOME_UNKNOWN";

    @Autowired private TenantNotificationManualReviewApplication manualReview;
    @Autowired private MerchantApplication merchants;
    @Autowired private MerchantMembershipRepository memberships;
    @Autowired private TenantOrderCommands orders;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void listsOnlyScopedSettlementNotificationsAndRechecksReadPermission() {
        var first = createOrder("REVIEW_FIRST");
        var other = createOrder("REVIEW_OTHER");
        var viewer = grantViewer(first.merchantId(), "viewer");
        grantViewer(other.merchantId(), "foreign");
        long manualId = insertIntents(first, 1, MANUAL, UNKNOWN).getFirst();
        insertIntents(first, 1, "RETRY_SCHEDULED", "DELIVERY_NOT_ACCEPTED");
        insertIntents(other, 1, MANUAL, UNKNOWN);
        jdbc.update("""
                insert into notification_events (merchant_id, order_id, ownership_mode, status, created_at, updated_at)
                values (?, ?, 'TENANT', 'MANUAL_INTERVENTION_REQUIRED', current_timestamp, current_timestamp)
                """, first.merchantId(), first.orderId());
        jdbc.update("""
                with legacy_order as (
                    insert into orders (customer_id, total_amount, currency, status, created_at, updated_at)
                    values ('fixture', 10, 'KRW', 'PAID', current_timestamp, current_timestamp)
                    returning id
                )
                insert into notification_events (order_id, status, created_at, updated_at)
                select id, 'MANUAL_INTERVENTION_REQUIRED', current_timestamp, current_timestamp from legacy_order
                """);

        var page = manualReview.list(first.merchantId(), "viewer", 0);
        assertThat(page.entries()).containsExactly(new ManualReview(manualId, first.orderId(), UNKNOWN,
                LocalDateTime.parse("2026-01-01T10:00:00"), LocalDateTime.parse("2026-01-01T10:01:00"),
                LocalDateTime.parse("2026-01-01T10:02:00")));
        assertThat(page.nextAfterNotificationId()).isNull();
        assertThat(jdbc.queryForObject("select status from notification_events where id = ?", String.class, manualId))
                .isEqualTo(MANUAL);
        assertForbidden(first.merchantId(), "foreign");

        viewer.revoke();
        memberships.saveAndFlush(viewer);
        assertForbidden(first.merchantId(), "viewer");
    }

    @Test
    void limitsEachPageAndReturnsAnExclusiveScopedCursor() {
        var order = createOrder("REVIEW_PAGINATION");
        var other = createOrder("REVIEW_OTHER");
        grantViewer(order.merchantId(), "viewer");
        var firstRows = insertIntents(order, 100, MANUAL, UNKNOWN).stream().sorted().toList();
        insertIntents(other, 1, MANUAL, UNKNOWN);
        long remaining = insertIntents(order, 1, MANUAL, UNKNOWN).getFirst();

        var first = manualReview.list(order.merchantId(), "viewer", 0);
        assertThat(first.entries()).extracting(ManualReview::notificationId).containsExactlyElementsOf(firstRows);
        assertThat(first.nextAfterNotificationId()).isEqualTo(firstRows.getLast());

        var second = manualReview.list(order.merchantId(), "viewer", first.nextAfterNotificationId());
        assertThat(second.entries()).extracting(ManualReview::notificationId).containsExactly(remaining);
        assertThat(second.nextAfterNotificationId()).isNull();
        assertThat(manualReview.list(order.merchantId(), "viewer", remaining).entries()).isEmpty();
        assertThatThrownBy(() -> manualReview.list(order.merchantId(), "viewer", -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void excludesUnrecognizedFailureTextFromTheProjection() {
        var order = createOrder("REVIEW_FAILURE");
        grantViewer(order.merchantId(), "viewer");
        insertIntents(order, 1, MANUAL, "unclassified adapter response body");

        assertThat(manualReview.list(order.merchantId(), "viewer", 0).entries())
                .extracting(ManualReview::failureCode).containsExactly("DELIVERY_UNCLASSIFIED");
    }

    private TenantOrder createOrder(String code) {
        long merchantId = merchants.registerMerchant(new MerchantRegistrationCommand(code, "Review", "UTC")).id();
        long storeId = merchants.registerStore(new StoreRegistrationCommand(merchantId, "STORE", "Store")).id();
        long orderId = orders.create(merchantId, new CreateTenantOrderCommand(storeId, "fixture",
                BigDecimal.TEN, "KRW")).orderId();
        return new TenantOrder(merchantId, orderId);
    }

    private MerchantMembership grantViewer(long merchantId, String actorId) {
        return memberships.saveAndFlush(new MerchantMembership(merchantId, actorId, MembershipRole.VIEWER));
    }

    private void assertForbidden(long merchantId, String actorId) {
        assertThatThrownBy(() -> manualReview.list(merchantId, actorId, 0))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.FORBIDDEN);
    }

    private List<Long> insertIntents(TenantOrder order, int count, String status, String failureCode) {
        return jdbc.queryForList("""
                with source as (
                    insert into settlements (merchant_id, order_id, ownership_mode, status, created_at, updated_at)
                    select ?, ?, 'TENANT', 'REQUESTED', current_timestamp, current_timestamp
                    from generate_series(1, ?)
                    returning id, merchant_id, order_id
                )
                insert into notification_events (merchant_id, order_id, source_settlement_id, ownership_mode,
                    event_type, template_key, status, failure_code, payload, failure_reason,
                    created_at, last_attempt_at, updated_at)
                select merchant_id, order_id, id, 'TENANT', 'SETTLEMENT_REQUESTED', 'tenant.settlement-requested.v1',
                    ?, ?, 'fixture payload', 'fixture reason',
                    timestamp '2026-01-01 10:00:00', timestamp '2026-01-01 10:01:00', timestamp '2026-01-01 10:02:00'
                from source
                returning id
                """, Long.class, order.merchantId(), order.orderId(), count, status, failureCode);
    }

    private record TenantOrder(long merchantId, long orderId) {
    }
}
