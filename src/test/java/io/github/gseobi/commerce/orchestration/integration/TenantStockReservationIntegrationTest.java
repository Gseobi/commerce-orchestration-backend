package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances.StockBalance;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockReservations;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockReservations.Demand;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
class TenantStockReservationIntegrationTest extends TestcontainersIntegrationSupport {

    private static final BigDecimal PRICE = new BigDecimal("10.00");

    @Autowired private TenantStockReservations reservations;
    @Autowired private TenantStockBalances stock;
    @Autowired private TenantCatalogApplication catalog;
    @Autowired private MerchantApplication merchants;
    @Autowired private TenantOrderCommands orders;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    @Test
    void reservesAllSkusAndTreatsExactReplayAsNoOp() {
        Tenant tenant = tenant("RESERVE-A", 5, 8);
        Demand first = new Demand(tenant.firstSku(), 2);
        Demand second = new Demand(tenant.secondSku(), 3);
        long order = order(tenant, List.of(first, second));

        assertThatThrownBy(() -> reservations.reserve(tenant.merchant(), tenant.store(), order, List.of(first, second)))
                .isInstanceOf(IllegalTransactionStateException.class);
        reserve(tenant, order, List.of(second, first));
        reserve(tenant, order, List.of(first, second));

        assertBalance(tenant, first.skuId(), 5, 2);
        assertBalance(tenant, second.skuId(), 8, 3);
        assertThat(movements(order)).containsExactly("RESERVED", "RESERVED");
        assertError(() -> reserve(tenant, order, List.of(first)), ErrorCode.INVALID_STOCK_RESERVATION);
        assertError(() -> reserve(tenant, order, List.of(new Demand(first.skuId(), 3), second)),
                ErrorCode.INVALID_STOCK_RESERVATION);
        assertThatThrownBy(() -> jdbc.update(
                "delete from inventory_stock_movements where merchant_id = ? and order_id = ?", tenant.merchant(), order))
                .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("journal is append-only");
    }

    @Test
    void shortageOnLaterSkuRollsBackEarlierBalanceAndJournal() {
        Tenant tenant = tenant("RESERVE-A", 5, 1);
        var demands = List.of(new Demand(tenant.secondSku(), 2), new Demand(tenant.firstSku(), 4));
        long order = order(tenant, demands);

        assertError(() -> reserve(tenant, order, demands), ErrorCode.INSUFFICIENT_STOCK);

        assertBalance(tenant, tenant.firstSku(), 5, 0);
        assertBalance(tenant, tenant.secondSku(), 1, 0);
        assertThat(movements(order)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from inventory_reservation_batches", Integer.class)).isZero();
    }

    @Test
    void competingMultiSkuReservationsUseSameLockOrderAndOneWins() throws Exception {
        Tenant tenant = tenant("RESERVE-A", 1, 1);
        var demands = List.of(new Demand(tenant.firstSku(), 1), new Demand(tenant.secondSku(), 1));
        long firstOrder = order(tenant, demands);
        long secondOrder = order(tenant, demands);
        CountDownLatch start = new CountDownLatch(1);

        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                start.await();
                return reserveIfAvailable(tenant, firstOrder, demands);
            });
            var second = workers.submit(() -> {
                start.await();
                return reserveIfAvailable(tenant, secondOrder, demands.reversed());
            });
            start.countDown();
            boolean firstWon = first.get(10, TimeUnit.SECONDS);
            assertThat(second.get(10, TimeUnit.SECONDS)).isNotEqualTo(firstWon);
            assertThat(movements(firstWon ? firstOrder : secondOrder)).containsExactly("RESERVED", "RESERVED");
            assertThat(movements(firstWon ? secondOrder : firstOrder)).isEmpty();
        }

        assertBalance(tenant, tenant.firstSku(), 1, 1);
        assertBalance(tenant, tenant.secondSku(), 1, 1);
    }

    @Test
    void terminalTransitionsUseStoredScopeAndAreSafeAfterDeactivation() {
        Tenant tenant = tenant("RESERVE-A", 7, 8);
        Tenant foreign = tenant("RESERVE-B", 1, 1);
        var demands = List.of(new Demand(tenant.firstSku(), 2), new Demand(tenant.secondSku(), 3));
        long released = order(tenant, demands);
        long committed = order(tenant, demands);
        reserve(tenant, released, demands);
        reserve(tenant, committed, demands);

        assertThat(tx(() -> reservations.release(foreign.merchant(), released))).isFalse();
        assertThat(tx(() -> reservations.commit(tenant.merchant(), Long.MAX_VALUE))).isFalse();

        jdbc.update("update merchants set status = 'SUSPENDED' where id = ?", tenant.merchant());
        assertThat(tx(() -> reservations.release(tenant.merchant(), released))).isTrue();
        assertThat(tx(() -> reservations.release(tenant.merchant(), released))).isFalse();
        assertError(() -> tx(() -> reservations.commit(tenant.merchant(), released)), ErrorCode.INVALID_STOCK_RESERVATION);
        assertThat(tx(() -> reservations.commit(tenant.merchant(), committed))).isTrue();
        assertThat(tx(() -> reservations.commit(tenant.merchant(), committed))).isFalse();
        assertError(() -> tx(() -> reservations.release(tenant.merchant(), committed)), ErrorCode.INVALID_STOCK_RESERVATION);
        jdbc.update("update merchants set status = 'ACTIVE' where id = ?", tenant.merchant());

        assertBalance(tenant, tenant.firstSku(), 5, 0);
        assertBalance(tenant, tenant.secondSku(), 5, 0);
        assertThat(movements(released)).containsExactly("RESERVED", "RESERVED", "RELEASED", "RELEASED");
        assertThat(movements(committed)).containsExactly("RESERVED", "RESERVED", "COMMITTED", "COMMITTED");
        assertError(() -> reserve(tenant, committed, demands), ErrorCode.INVALID_STOCK_RESERVATION);
    }

    @Test
    void databaseScopeRejectsForeignOrderAndWrongPersistedQuantity() {
        Tenant tenant = tenant("RESERVE-A", 5, 8);
        Tenant foreign = tenant("RESERVE-B", 5, 8);
        long foreignOrder = order(foreign, List.of(new Demand(foreign.firstSku(), 3)));
        long ownOrder = order(tenant, List.of(new Demand(tenant.firstSku(), 3)));

        assertThatThrownBy(() -> reserve(tenant, foreignOrder, List.of(new Demand(tenant.firstSku(), 3))))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("fk_inventory_reservation_batches_order");
        assertThatThrownBy(() -> reserve(tenant, ownOrder, List.of(new Demand(tenant.firstSku(), 2))))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("fk_inventory_reservation_items_line");

        assertBalance(tenant, tenant.firstSku(), 5, 0);
        assertThat(movements(ownOrder)).isEmpty();
    }

    @Test
    void upgradingFromV25PreservesOpeningBalanceWithoutFabricatingMovements() {
        String schema = "test_v25_stock_" + UUID.randomUUID().toString().replace("-", "");
        var source = new DriverManagerDataSource(POSTGRESQL_CONTAINER.getJdbcUrl()
                + (POSTGRESQL_CONTAINER.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=" + schema,
                POSTGRESQL_CONTAINER.getUsername(), POSTGRESQL_CONTAINER.getPassword());
        var isolated = new JdbcTemplate(source);

        try {
            Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("25").load().migrate();
            isolated.update("""
                    insert into merchants (id, code, name, status, timezone, default_recovery_policy, created_at, updated_at)
                    values (1, 'FIXTURE', 'Shop', 'ACTIVE', 'UTC', 'MANUAL_REVIEW', now(), now())
                    """);
            isolated.update("""
                    insert into stores (id, merchant_id, code, name, status, timezone, recovery_policy, created_at, updated_at)
                    values (1, 1, 'S1', 'Store', 'ACTIVE', 'UTC', 'MANUAL_REVIEW', now(), now())
                    """);
            isolated.update("insert into catalog_products (id, merchant_id, name) values (1, 1, 'Shirt')");
            isolated.update("""
                    insert into catalog_skus (id, merchant_id, product_id, sku_code, unit_price, currency)
                    values (1, 1, 1, 'SKU-1', 10, 'KRW')
                    """);
            isolated.update("""
                    insert into inventory_stock_balances (merchant_id, store_id, sku_id, on_hand)
                    values (1, 1, 1, 5)
                    """);

            Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("26").load().migrate();

            assertThat(isolated.queryForMap("select on_hand, reserved from inventory_stock_balances"))
                    .containsEntry("on_hand", 5L).containsEntry("reserved", 0L);
            assertThat(isolated.queryForObject("select count(*) from inventory_stock_movements", Integer.class)).isZero();
        } finally {
            jdbc.execute("drop schema if exists " + schema + " cascade");
        }
    }

    private Tenant tenant(String code, long firstStock, long secondStock) {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand(code, "Stock shop", "UTC")).id();
        long store = merchants.registerStore(new StoreRegistrationCommand(merchant, "S-1", "Store")).id();
        long product = catalog.registerProduct(merchant, "Shirt");
        long firstSku = catalog.registerSku(merchant, product, "SKU-1", PRICE, "KRW");
        long secondSku = catalog.registerSku(merchant, product, "SKU-2", PRICE, "KRW");
        assertThat(stock.open(merchant, store, firstSku, firstStock)).isTrue();
        assertThat(stock.open(merchant, store, secondSku, secondStock)).isTrue();
        return new Tenant(merchant, store, firstSku, secondSku);
    }

    private long order(Tenant tenant, List<Demand> demands) {
        BigDecimal total = PRICE.multiply(BigDecimal.valueOf(demands.stream().mapToLong(Demand::quantity).sum()));
        long order = orders.create(tenant.merchant(), new CreateTenantOrderCommand(
                tenant.store(), "fixture", total, "KRW")).orderId();
        for (Demand demand : demands) {
            jdbc.update("""
                    insert into tenant_order_lines
                        (merchant_id, order_id, sku_id, sku_code, product_name, quantity, unit_price, currency)
                    values (?, ?, ?, 'FIXTURE', 'Shirt', ?, ?, 'KRW')
                    """, tenant.merchant(), order, demand.skuId(), demand.quantity(), PRICE);
        }
        return order;
    }

    private void assertBalance(Tenant tenant, long sku, long onHand, long reserved) {
        assertThat(stock.find(tenant.merchant(), tenant.store(), sku)).contains(new StockBalance(onHand, reserved));
    }

    private boolean reserveIfAvailable(Tenant tenant, long order, List<Demand> demands) {
        try {
            reserve(tenant, order, demands);
            return true;
        } catch (BusinessException ex) {
            if (ex.getErrorCode() != ErrorCode.INSUFFICIENT_STOCK) {
                throw ex;
            }
            return false;
        }
    }

    private void reserve(Tenant tenant, long order, List<Demand> demands) {
        tx(() -> {
            reservations.reserve(tenant.merchant(), tenant.store(), order, demands);
            return null;
        });
    }

    private <T> T tx(Supplier<T> action) {
        return new TransactionTemplate(transactions).execute(transaction -> action.get());
    }

    private List<String> movements(long order) {
        return jdbc.queryForList("""
                select movement_kind from inventory_stock_movements where order_id = ? order by id
                """, String.class, order);
    }

    private void assertError(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(code);
    }

    private record Tenant(long merchant, long store, long firstSku, long secondSku) {}
}
