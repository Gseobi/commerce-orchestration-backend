package io.github.gseobi.commerce.orchestration.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockShortages;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantLineOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest
class StockWebhookIntegrationTest extends TestcontainersIntegrationSupport {

    @Autowired private MerchantApplication merchants;
    @Autowired private TenantCatalogApplication catalog;
    @Autowired private TenantStockBalances balances;
    @Autowired private TenantStockShortages shortages;
    @Autowired private TenantOrderCommands orders;
    @Autowired private StockWebhookStore store;
    @Autowired private JdbcTemplate jdbc;
    private final HttpClient client = mock(HttpClient.class);
    private final URI url = URI.create("https://stock.example.invalid/events");
    private long merchant;
    private StockWebhookScheduler worker;

    @BeforeEach
    void seed() {
        merchant = merchants.registerMerchant(new MerchantRegistrationCommand("STOCK", "Shop", "UTC")).id();
        long store = merchants.registerStore(new StoreRegistrationCommand(merchant, "STORE", "Store")).id();
        long product = catalog.registerProduct(merchant, "Shirt");
        long sku = catalog.registerSku(merchant, product, "SKU-1", new BigDecimal("10.00"), "KRW");
        assertThat(balances.open(merchant, store, sku, 2)).isTrue();
        assertThat(shortages.configure(merchant, store, sku, 1)).isTrue();
        orders.createLineOrder(merchant, UUID.randomUUID(), new CreateTenantLineOrderCommand(
                store, "fixture", List.of(new CreateTenantLineOrderCommand.Item(sku, 1))));
        long movement = shortages.history(merchant, store, sku, 0, 1).getFirst().movementId();

        jdbc.update("insert into stock_shortage_notification_inbox (movement_id) values (?)", movement);
        worker = new StockWebhookScheduler(this.store, merchant, url, "test", client);
    }

    @Test
    void pinsDestinationAndReusesKeyAfterExplicitThrottle() throws Exception {
        HttpResponse<Void> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(429, 202);
        when(client.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<Void>>any()))
                .thenReturn(response);
        new StockWebhookScheduler(store, merchant + 1, url, "other", client).dispatch();
        verifyNoInteractions(client);
        worker.dispatch();
        assertThat(status()).isEqualTo("RETRY");
        jdbc.update("update stock_shortage_notification_inbox set next_attempt_at = current_timestamp");
        new StockWebhookScheduler(store, merchant, url.resolve("/other"), "test", client).dispatch();
        assertThat(status()).isEqualTo("RETRY");
        worker.dispatch();
        worker.dispatch();
        assertThat(status()).isEqualTo("ACCEPTED");
        var requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, times(2)).send(requests.capture(), any());
        assertThat(requests.getAllValues()).allSatisfy(request -> {
            assertThat(request.uri()).isEqualTo(url);
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.headers().firstValue("Idempotency-Key").orElseThrow())
                    .isEqualTo("stock-" + merchant + "-" + jdbc.queryForObject(
                            "select movement_id from stock_shortage_notification_inbox", Long.class));
        });
    }

    @Test
    void timeoutRequiresReviewAndCannotBeAutomaticallyReplayed() throws Exception {
        when(client.send(any(), any())).thenThrow(new java.net.http.HttpTimeoutException("timeout"));
        worker.dispatch();
        worker.dispatch();
        assertThat(status()).isEqualTo("REVIEW");
        verify(client).send(any(), any());
    }

    @Test
    void expiredClaimsCannotOverwriteReview() {
        var claim = store.claim(merchant, "a".repeat(64)).orElseThrow();
        assertThat(store.claim(merchant, "a".repeat(64))).isEmpty();
        jdbc.update("update stock_shortage_notification_inbox set lease_until = current_timestamp");
        long other = merchants.registerMerchant(new MerchantRegistrationCommand("SECOND", "Other", "UTC")).id();
        new StockWebhookScheduler(store, other, url, "test", client).dispatch();
        assertThat(status()).isEqualTo("PROCESSING");
        worker.dispatch();
        store.finish(claim, 200);
        assertThat(status()).isEqualTo("REVIEW");
        verifyNoInteractions(client);
    }

    @Test
    void rejectsUnencryptedEndpoint() {
        assertThatThrownBy(() -> new StockWebhookScheduler(store, merchant,
                URI.create("http://stock.example.invalid"), "test", client))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private String status() {
        return jdbc.queryForObject("select status from stock_shortage_notification_inbox", String.class);
    }
}
