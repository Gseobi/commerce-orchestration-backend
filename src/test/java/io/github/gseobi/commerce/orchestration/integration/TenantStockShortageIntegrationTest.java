package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockShortages;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances.StockBalance;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockReservations;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockReservations.Demand;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantStockShortageEvent;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
class TenantStockShortageIntegrationTest extends TestcontainersIntegrationSupport {

    private static final BigDecimal PRICE = new BigDecimal("10.00");

    @Autowired private TenantStockReservations reservations;
    @Autowired private TenantStockShortages shortages;
    @Autowired private TenantStockBalances stock;
    @Autowired private TenantCatalogApplication catalog;
    @Autowired private MerchantApplication merchants;
    @Autowired private TenantOrderCommands orders;
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    @Test
    void recordsCrossingOnceAndPreservesSnapshotsAcrossReleaseAndThresholdChange() {
        Tenant tenant = tenant("SHORT-A", 8, 1);
        assertThat(shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 5)).isTrue();
        var demands = List.of(new Demand(tenant.firstSku(), 4));
        long first = order(tenant, demands);
        reserve(tenant, first, demands);
        reserve(tenant, first, demands);
        var firstEvent = history(tenant).getFirst();
        assertThat(outbox(tenant)).containsExactly(new TenantStockShortageEvent(tenant.merchant(),
                tenant.store(), first, tenant.firstSku(), firstEvent.movementId(), 5, 8, 4));
        assertThat(firstEvent.orderId()).isEqualTo(first);
        assertThat(firstEvent.threshold()).isEqualTo(5);
        assertThat(firstEvent.availableBefore()).isEqualTo(8);
        assertThat(firstEvent.availableAfter()).isEqualTo(4);
        assertThat(firstEvent.createdAt()).isNotNull();
        assertThat(history(tenant)).hasSize(1);

        tx(() -> reservations.release(tenant.merchant(), first));
        shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 6);
        var secondDemand = List.of(new Demand(tenant.firstSku(), 2));
        long second = order(tenant, secondDemand);
        reserve(tenant, second, secondDemand);
        tx(() -> reservations.commit(tenant.merchant(), second));
        tx(() -> reservations.commit(tenant.merchant(), second));

        assertThat(history(tenant)).hasSize(2);
        assertThat(history(tenant).getFirst()).isEqualTo(firstEvent);
        var next = shortages.history(tenant.merchant(), tenant.store(), tenant.firstSku(), firstEvent.movementId(), 1);
        assertThat(next).hasSize(1);
        assertThat(next.getFirst().threshold()).isEqualTo(6);
        assertThat(next.getFirst().availableAfter()).isEqualTo(6);
        assertThat(shortages.history(tenant.merchant(), tenant.store(), tenant.firstSku(),
                next.getFirst().movementId(), 100)).isEmpty();
        assertThat(outbox(tenant)).hasSize(2);
        assertBalance(tenant, tenant.firstSku(), 6, 0);
    }

    @Test
    void doesNotRetroactivelyDetectAndSupportsZeroAndDisabledThresholds() {
        Tenant tenant = tenant("SHORT-A", 5, 1);
        assertThat(shortages.threshold(tenant.merchant(), tenant.store(), tenant.firstSku())).isEmpty();
        shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 5);
        var firstDemand = List.of(new Demand(tenant.firstSku(), 1));
        long first = order(tenant, firstDemand);
        reserve(tenant, first, firstDemand);
        assertThat(history(tenant)).isEmpty();
        shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 0);
        assertThat(shortages.threshold(tenant.merchant(), tenant.store(), tenant.firstSku())).hasValue(0);
        var rest = List.of(new Demand(tenant.firstSku(), 4));
        long second = order(tenant, rest);
        reserve(tenant, second, rest);
        assertThat(history(tenant)).singleElement().satisfies(event -> {
            assertThat(event.threshold()).isZero();
            assertThat(event.availableBefore()).isEqualTo(4);
            assertThat(event.availableAfter()).isZero();
        });
        assertThat(shortages.disable(tenant.merchant(), tenant.store(), tenant.firstSku())).isTrue();
        assertThat(shortages.disable(tenant.merchant(), tenant.store(), tenant.firstSku())).isFalse();
        tx(() -> reservations.release(tenant.merchant(), second));
        reserve(tenant, order(tenant, rest), rest);
        assertThat(history(tenant)).hasSize(1);
        assertThat(outbox(tenant)).singleElement().satisfies(event -> assertThat(event.orderId()).isEqualTo(second));
    }

    @Test
    void sameOrderCanCrossTwoSkuThresholdsWithoutDuplicatingEitherOnReplay() {
        Tenant tenant = tenant("SHORT-A", 2, 1);
        shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 1);
        shortages.configure(tenant.merchant(), tenant.store(), tenant.secondSku(), 0);
        var demands = List.of(new Demand(tenant.firstSku(), 1), new Demand(tenant.secondSku(), 1));
        long order = order(tenant, demands);
        reserve(tenant, order, demands);
        reserve(tenant, order, demands);

        var events = outbox(tenant);
        assertThat(events).extracting(TenantStockShortageEvent::skuId)
                .containsExactlyInAnyOrder(tenant.firstSku(), tenant.secondSku());
        assertThat(events).extracting(TenantStockShortageEvent::movementId).doesNotHaveDuplicates();
    }

    @Test
    void concurrentReservationsRecordOnlyTheCrossingMovement() throws Exception {
        Tenant tenant = tenant("SHORT-A", 4, 1);
        shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 2);
        var demand = List.of(new Demand(tenant.firstSku(), 2));
        long first = order(tenant, demand);
        long second = order(tenant, demand);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> { start.await(); reserve(tenant, first, demand); return true; });
            var b = workers.submit(() -> { start.await(); reserve(tenant, second, demand); return true; });
            start.countDown();
            assertThat(a.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(b.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(outbox(tenant)).hasSize(1);
        assertBalance(tenant, tenant.firstSku(), 4, 4);
        assertThat(history(tenant)).singleElement().satisfies(event -> {
            assertThat(event.availableBefore()).isEqualTo(4);
            assertThat(event.availableAfter()).isEqualTo(2);
        });
    }

    @Test
    void laterSkuFailureAndCallerRollbackRemoveCrossingTogetherWithReservation() {
        Tenant tenant = tenant("SHORT-A", 4, 1);
        shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 2);
        var demand = List.of(new Demand(tenant.firstSku(), 2), new Demand(tenant.secondSku(), 2));
        long first = order(tenant, demand);
        assertError(() -> reserve(tenant, first, demand), ErrorCode.INSUFFICIENT_STOCK);
        assertBalance(tenant, tenant.firstSku(), 4, 0);
        assertThat(history(tenant)).isEmpty();
        assertThat(movements(first)).isEmpty();
        var single = List.of(new Demand(tenant.firstSku(), 2));
        long second = order(tenant, single);
        assertThatThrownBy(() -> tx(() -> {
            reservations.reserve(tenant.merchant(), tenant.store(), second, single);
            throw new IllegalStateException("synthetic caller failure");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(history(tenant)).isEmpty();
        assertThat(movements(second)).isEmpty();
        assertThat(outbox(tenant)).isEmpty();
        assertBalance(tenant, tenant.firstSku(), 4, 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"inventory_shortage_events", "outbox_events"})
    void persistenceFailureRollsBackStockJournalHistoryAndOutbox(String table) {
        Tenant tenant = tenant("SHORT-A", 4, 1);
        shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 2);
        var demand = List.of(new Demand(tenant.firstSku(), 2));
        long order = order(tenant, demand);
        jdbc.execute("""
                create function fail_shortage_fixture() returns trigger language plpgsql as $$
                begin raise exception 'synthetic persistence failure'; end; $$
                """);
        jdbc.execute("""
                create trigger fail_shortage_fixture before insert on %s
                for each row execute function fail_shortage_fixture()
                """.formatted(table));
        try {
            assertThatThrownBy(() -> reserve(tenant, order, demand)).hasStackTraceContaining("synthetic persistence failure");
            assertBalance(tenant, tenant.firstSku(), 4, 0);
            assertThat(history(tenant)).isEmpty();
            assertThat(movements(order)).isEmpty();
            assertThat(outbox(tenant)).isEmpty();
        } finally {
            jdbc.execute("drop trigger fail_shortage_fixture on " + table);
            jdbc.execute("drop function fail_shortage_fixture()");
        }
    }

    @Test
    void rejectsForeignScopeAndHistoryMutationAndValidatesInputs() {
        Tenant tenant = tenant("SHORT-A", 4, 1);
        Tenant foreign = tenant("SHORT-B", 4, 1);
        assertThat(shortages.configure(tenant.merchant(), tenant.store(), foreign.firstSku(), 2)).isFalse();
        assertThatThrownBy(() -> shortages.configure(foreign.merchant(), tenant.store(), tenant.firstSku(), 2))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> shortages.threshold(0, tenant.store(), tenant.firstSku()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> shortages.history(tenant.merchant(), tenant.store(), tenant.firstSku(), 0, 101))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> shortages.history(tenant.merchant(), tenant.store(), tenant.firstSku(), -1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jdbc.update("""
                insert into inventory_shortage_thresholds (merchant_id, store_id, sku_id, threshold) values (?, ?, ?, 2)
                """, tenant.merchant(), tenant.store(), foreign.firstSku()))
                .isInstanceOf(DataIntegrityViolationException.class);
        shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 2);
        var demand = List.of(new Demand(tenant.firstSku(), 2));
        reserve(tenant, order(tenant, demand), demand);
        assertThat(history(foreign)).isEmpty();
        assertThat(shortages.history(tenant.merchant(), tenant.store(), foreign.firstSku(), 0, 100)).isEmpty();
        assertThatThrownBy(() -> jdbc.update("update inventory_shortage_events set threshold = 1"))
                .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("history is append-only");
        assertThatThrownBy(() -> jdbc.update("delete from inventory_shortage_events"))
                .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("history is append-only");
        var extraDemand = List.of(new Demand(tenant.secondSku(), 1));
        long extraOrder = order(tenant, extraDemand);
        reserve(tenant, extraOrder, extraDemand);
        long unrecordedMovement = jdbc.queryForObject(
                "select id from inventory_stock_movements where order_id = ?", Long.class, extraOrder);
        assertThatThrownBy(() -> jdbc.update("""
                insert into inventory_shortage_events
                    (movement_id, merchant_id, order_id, store_id, sku_id, threshold, available_before, available_after)
                values (?, ?, ?, ?, ?, 2, 4, 2)
                """, unrecordedMovement, foreign.merchant(), extraOrder, foreign.store(), foreign.firstSku()))
                .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("fk_inventory_shortage_event_");
    }

    @Test
    void unconfiguredBalanceAndMaximumThresholdDoNotFabricateCrossings() {
        Tenant tenant = tenant("SHORT-A", 5, 1);
        var demand = List.of(new Demand(tenant.firstSku(), 1));
        reserve(tenant, order(tenant, demand), demand);
        assertThat(history(tenant)).isEmpty();
        assertThat(shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), Long.MAX_VALUE)).isTrue();
        reserve(tenant, order(tenant, demand), demand);
        assertThat(history(tenant)).isEmpty();
        assertThat(shortages.configure(tenant.merchant(), tenant.store(), Long.MAX_VALUE, 0)).isFalse();
        assertThat(shortages.disable(tenant.merchant(), tenant.store(), Long.MAX_VALUE)).isFalse();
        assertThatThrownBy(() -> shortages.history(tenant.merchant(), tenant.store(), tenant.firstSku(), 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void configurationWaitsForReservationAndCannotRewriteItsThresholdSnapshot() throws Exception {
        Tenant tenant = tenant("SHORT-A", 4, 1);
        shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 2);
        var demand = List.of(new Demand(tenant.firstSku(), 2));
        long order = order(tenant, demand);
        var reserved = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var reservation = workers.submit(() -> tx(() -> {
                reservations.reserve(tenant.merchant(), tenant.store(), order, demand);
                reserved.countDown();
                try {
                    if (!finish.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting for concurrent configuration");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
                return true;
            }));
            try {
                assertThat(reserved.await(10, TimeUnit.SECONDS)).isTrue();
                var configuring = new CountDownLatch(1);
                var configured = workers.submit(() -> {
                    configuring.countDown();
                    return shortages.configure(tenant.merchant(), tenant.store(), tenant.firstSku(), 0);
                });
                assertThat(configuring.await(10, TimeUnit.SECONDS)).isTrue();
                finish.countDown();
                assertThat(reservation.get(10, TimeUnit.SECONDS)).isTrue();
                assertThat(configured.get(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                finish.countDown();
            }
        }
        assertThat(shortages.threshold(tenant.merchant(), tenant.store(), tenant.firstSku())).hasValue(0);
        assertThat(history(tenant)).singleElement().satisfies(event -> assertThat(event.threshold()).isEqualTo(2));
    }

    @Test
    void upgradingV26PreservesExistingBalanceAndMovementWithoutBackfill() {
        String schema = "test_v26_shortage_" + UUID.randomUUID().toString().replace("-", "");
        var source = new DriverManagerDataSource(POSTGRESQL_CONTAINER.getJdbcUrl()
                + (POSTGRESQL_CONTAINER.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=" + schema,
                POSTGRESQL_CONTAINER.getUsername(), POSTGRESQL_CONTAINER.getPassword());
        var isolated = new JdbcTemplate(source);
        try {
            Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("26").load().migrate();
            isolated.update("""
                    insert into merchants(id,code,name,status,timezone,default_recovery_policy,created_at,updated_at)
                    values(1,'FIXTURE','Shop','ACTIVE','UTC','MANUAL_REVIEW',now(),now())
                    """);
            isolated.update("""
                    insert into stores(id,merchant_id,code,name,status,timezone,recovery_policy,created_at,updated_at)
                    values(1,1,'S1','Store','ACTIVE','UTC','MANUAL_REVIEW',now(),now())
                    """);
            isolated.update("insert into catalog_products(id,merchant_id,name) values(1,1,'Shirt')");
            isolated.update("""
                    insert into catalog_skus(id,merchant_id,product_id,sku_code,unit_price,currency)
                    values(1,1,1,'SKU-1',10,'KRW')
                    """);
            isolated.update("""
                    insert into inventory_stock_balances(merchant_id,store_id,sku_id,on_hand,reserved) values(1,1,1,5,2)
                    """);
            isolated.update("""
                    insert into orders(id,customer_id,total_amount,currency,status,created_at,updated_at,ownership_mode,
                        merchant_id,store_id,store_timezone,store_recovery_policy)
                    values(1,'fixture',20,'KRW','CREATED',now(),now(),'TENANT',1,1,'UTC','MANUAL_REVIEW')
                    """);
            isolated.update("""
                    insert into tenant_order_lines(merchant_id,order_id,sku_id,sku_code,product_name,quantity,unit_price,currency)
                    values(1,1,1,'SKU-1','Shirt',2,10,'KRW')
                    """);
            isolated.update("insert into inventory_reservation_batches(merchant_id,order_id,store_id) values(1,1,1)");
            isolated.update("""
                    insert into inventory_reservation_items(merchant_id,order_id,store_id,sku_id,quantity) values(1,1,1,1,2)
                    """);
            isolated.update("""
                    insert into inventory_stock_movements(merchant_id,order_id,sku_id,quantity,movement_kind)
                    values(1,1,1,2,'RESERVED')
                    """);
            var balance = isolated.queryForMap("select * from inventory_stock_balances");
            var movement = isolated.queryForMap("select * from inventory_stock_movements");
            Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("27").load().migrate();
            assertThat(isolated.queryForMap("select * from inventory_stock_balances")).isEqualTo(balance);
            assertThat(isolated.queryForMap("select * from inventory_stock_movements")).isEqualTo(movement);
            assertThat(isolated.queryForObject("select count(*) from inventory_shortage_thresholds", Integer.class)).isZero();
            assertThat(isolated.queryForObject("select count(*) from inventory_shortage_events", Integer.class)).isZero();
        } finally {
            jdbc.execute("drop schema if exists " + schema + " cascade");
        }
    }

    private List<TenantStockShortages.Shortage> history(Tenant tenant) {
        return shortages.history(tenant.merchant(), tenant.store(), tenant.firstSku(), 0, 100);
    }

    private List<TenantStockShortageEvent> outbox(Tenant tenant) {
        return jdbc.query("""
                select payload from outbox_events
                where ownership_mode = 'TENANT' and merchant_id = ? and status = 'READY'
                  and topic = 'commerce.tenant.stock.shortage' and event_type = 'TENANT_STOCK_SHORTAGE'
                  and order_id = (payload::jsonb ->> 'orderId')::bigint
                order by id
                """, (row, index) -> {
                    try {
                        return mapper.readValue(row.getString("payload"), TenantStockShortageEvent.class);
                    } catch (java.io.IOException exception) {
                        throw new IllegalStateException(exception);
                    }
                }, tenant.merchant());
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
