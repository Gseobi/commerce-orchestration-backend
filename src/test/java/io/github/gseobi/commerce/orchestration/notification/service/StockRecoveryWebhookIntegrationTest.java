package io.github.gseobi.commerce.orchestration.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;


import io.github.gseobi.commerce.orchestration.admin.api.TenantStockShortageRecoveryApplication;
import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockShortages;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.entity.MembershipRole;
import io.github.gseobi.commerce.orchestration.merchant.entity.MerchantMembership;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantMembershipRepository;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantLineOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest(properties = "app.tenant-stock-shortage.enabled=true")
@DirtiesContext
class StockRecoveryWebhookIntegrationTest extends TestcontainersIntegrationSupport {

    @Autowired private MerchantApplication merchants;
    @Autowired private TenantCatalogApplication catalog;
    @Autowired private TenantStockBalances balances;
    @Autowired private TenantStockShortages shortages;
    @Autowired private TenantOrderCommands orders;
    @Autowired private StockWebhookStore store;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MerchantMembershipRepository memberships;
    @Autowired private TenantStockShortageRecoveryApplication recovery;
    @Autowired private TransactionTemplate transactions;

    @Test
    void requeuesOnceAndDeliversRecoveredMovementThroughKafkaToWebhook() throws Exception {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand("RECOVERY", "Shop", "UTC")).id();
        long shop = merchants.registerStore(new StoreRegistrationCommand(merchant, "STORE", "Store")).id();
        memberships.saveAndFlush(new MerchantMembership(merchant, "operator", MembershipRole.OPERATOR));
        long product = catalog.registerProduct(merchant, "Shirt");
        long sku = catalog.registerSku(merchant, product, "SKU-1", new BigDecimal("10.00"), "KRW");
        assertThat(balances.open(merchant, shop, sku, 2)).isTrue();
        assertThat(shortages.configure(merchant, shop, sku, 1)).isTrue();

        // Commit the failure fixture with the order so the scheduler cannot publish it first.
        Long id = transactions.execute(tx -> {
            orders.createLineOrder(merchant, UUID.randomUUID(), new CreateTenantLineOrderCommand(
                    shop, "fixture", List.of(new CreateTenantLineOrderCommand.Item(sku, 1))));
            return jdbc.queryForObject("""
                    update outbox_events set status = 'DEAD_LETTER', version = 3,
                        failure_code = 'Timeout', dead_lettered_at = current_timestamp, next_attempt_at = null
                    where merchant_id = ? and event_type = 'TENANT_STOCK_SHORTAGE' returning id
                    """, Long.class, merchant);
        });
        long movement = shortages.history(merchant, shop, sku, 0, 1).getFirst().movementId();
        assertThat(recovery.requeue(merchant, "operator", id, 3)).isTrue();
        assertThat(recovery.requeue(merchant, "operator", id, 3)).isFalse();
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where merchant_id = ? and action = 'TENANT_STOCK_SHORTAGE_REQUEUED'
                """, Long.class, merchant)).isOne();

        Awaitility.await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
            assertThat(jdbc.queryForObject("select status from outbox_events where id = ?", String.class, id))
                    .isEqualTo("PUBLISHED");
            assertThat(jdbc.queryForList("select movement_id from stock_shortage_notification_inbox", Long.class))
                    .containsExactly(movement);
        });

        HttpClient client = mock(HttpClient.class);
        HttpResponse<Void> accepted = mock(HttpResponse.class);
        when(accepted.statusCode()).thenReturn(202);
        when(client.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<Void>>any()))
                .thenReturn(accepted);
        var worker = new StockWebhookScheduler(store, merchant, URI.create("https://stock.example.invalid/events"),
                "test", client);
        worker.dispatch();
        worker.dispatch();
        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(request.capture(), any());
        assertThat(request.getValue().headers().firstValue("Idempotency-Key"))
                .contains("stock-" + merchant + "-" + movement);
        assertThat(jdbc.queryForObject("""
                select status from stock_shortage_notification_inbox where movement_id = ?
                """, String.class, movement)).isEqualTo("ACCEPTED");
    }
}
