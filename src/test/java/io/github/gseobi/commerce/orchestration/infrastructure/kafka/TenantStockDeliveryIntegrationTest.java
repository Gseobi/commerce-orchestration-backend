package io.github.gseobi.commerce.orchestration.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest(properties = "app.tenant-stock-shortage.enabled=true")
@DirtiesContext
class TenantStockDeliveryIntegrationTest extends TestcontainersIntegrationSupport {

    @Autowired private MerchantApplication merchants;
    @Autowired private TenantCatalogApplication catalog;
    @Autowired private TenantStockBalances balances;
    @Autowired private TenantStockShortages shortages;
    @Autowired private TenantOrderCommands orders;
    @Autowired private TenantStockShortageListener listener;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void reviewIsScopedToOneOffsetAndKeepsOriginalEvidence() {
        String topic = "fixture-" + UUID.randomUUID();
        jdbc.update("""
                insert into tenant_consumer_failures(topic, partition_id, record_offset, failure_type)
                values (?, 0, 1, 'Fixture'), (?, 1, 1, 'Fixture')
                """, topic, topic);
        String review = """
                insert into tenant_consumer_failure_reviews
                    (topic, partition_id, record_offset, outcome, evidence_ref)
                values (?, 0, ?, ?, ?) on conflict do nothing
                """;
        var violation = org.springframework.dao.DataIntegrityViolationException.class;
        assertThatThrownBy(() -> jdbc.update(review, topic, 2, "RECOVERED", UUID.randomUUID()))
                .isInstanceOf(violation);
        assertThatThrownBy(() -> jdbc.update(review, topic, 1, "UNKNOWN", UUID.randomUUID()))
                .isInstanceOf(violation);
        UUID evidence = UUID.randomUUID();
        assertThat(jdbc.update(review, topic, 1, "ALREADY_APPLIED", evidence)).isOne();
        assertThat(jdbc.update(review, topic, 1, "RECOVERED", UUID.randomUUID())).isZero();
        assertThat(jdbc.queryForList("select partition_id from pending_consumer_failures where topic = ?",
                Integer.class, topic)).containsExactly(1);
        assertThat(jdbc.queryForObject("select count(*) from tenant_consumer_failures where topic = ?",
                Long.class, topic)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("""
                select reviewed_by = session_user and evidence_ref = ? from tenant_consumer_failure_reviews
                where topic = ?
                """, Boolean.class, evidence, topic)).isTrue();
        assertThatThrownBy(() -> jdbc.update("delete from tenant_consumer_failure_reviews where topic = ?", topic))
                .isInstanceOf(violation);
        assertThatThrownBy(() -> jdbc.update("""
                update tenant_consumer_failure_reviews set outcome = 'RECOVERED' where topic = ?
                """, topic)).isInstanceOf(violation);
    }

    @Test
    void deliversThroughKafkaAndDeduplicatesReplayAgainstImmutableHistory(
            @Autowired org.springframework.kafka.core.KafkaTemplate<String, String> kafka) throws Exception {
        var metadata = kafka.send(io.github.gseobi.commerce.orchestration.outbox.api.TenantStockShortageEvent.TOPIC,
                "1", "{invalid").get(15, java.util.concurrent.TimeUnit.SECONDS).getRecordMetadata();
        Awaitility.await().atMost(Duration.ofSeconds(45)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("""
                        select count(*) from tenant_consumer_failures
                        where topic = ? and partition_id = ? and record_offset = ?
                        """, Long.class, metadata.topic(), metadata.partition(), metadata.offset())).isOne());
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand("STOCK", "Shop", "UTC")).id();
        long store = merchants.registerStore(new StoreRegistrationCommand(merchant, "STORE", "Store")).id();
        long product = catalog.registerProduct(merchant, "Shirt");
        long sku = catalog.registerSku(merchant, product, "SKU-1", new BigDecimal("10.00"), "KRW");
        assertThat(balances.open(merchant, store, sku, 2)).isTrue();
        assertThat(shortages.configure(merchant, store, sku, 1)).isTrue();
        orders.createLineOrder(merchant, UUID.randomUUID(), new CreateTenantLineOrderCommand(
                store, "fixture", List.of(new CreateTenantLineOrderCommand.Item(sku, 1))));
        long movement = shortages.history(merchant, store, sku, 0, 1).getFirst().movementId();

        Awaitility.await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
            assertThat(jdbc.queryForObject("select status from outbox_events where event_type = 'TENANT_STOCK_SHORTAGE'",
                    String.class)).isEqualTo("PUBLISHED");
            assertThat(jdbc.queryForList("select movement_id from stock_shortage_notification_inbox", Long.class))
                    .containsExactly(movement);
        });
        String payload = jdbc.queryForObject("select payload from outbox_events where event_type = 'TENANT_STOCK_SHORTAGE'",
                String.class);
        listener.receive(payload);
        assertThat(inboxSize()).isOne();
        jdbc.update("delete from stock_shortage_notification_inbox");
        listener.receive(jdbc.queryForObject("select jsonb_set(?::jsonb, '{merchantId}', '999999')::text",
                String.class, payload));
        assertThat(inboxSize()).isZero();
        listener.receive(payload);
        assertThat(inboxSize()).isOne();
        assertThat(jdbc.queryForObject("select count(*) from notification_events", Long.class)).isZero();
    }

    private long inboxSize() {
        return jdbc.queryForObject("select count(*) from stock_shortage_notification_inbox", Long.class);
    }
}
