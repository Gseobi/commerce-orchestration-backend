package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances.StockBalance;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.inventory.api.StockAdjustments;
import io.github.gseobi.commerce.orchestration.inventory.api.StockAdjustments.Change;
import io.github.gseobi.commerce.orchestration.inventory.api.StockAdjustments.Kind;
import io.github.gseobi.commerce.orchestration.inventory.api.StockAdjustments.Scope;
import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
class TenantStockBalanceIntegrationTest extends TestcontainersIntegrationSupport {

    @Autowired
    private TenantStockBalances stock;

    @Autowired
    private TenantCatalogApplication catalog;

    @Autowired
    private MerchantApplication merchants;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void manualChangesRespectReservationsAndReplay(@Autowired StockAdjustments adjustments) {
        Tenant t = tenant("ADJUST");
        var scope = new Scope(t.merchant(), t.store(), t.sku());
        stock.open(t.merchant(), t.store(), t.sku(), 10);
        jdbc.update("update inventory_stock_balances set reserved=4 where merchant_id=? and store_id=? and sku_id=?",
                t.merchant(), t.store(), t.sku());
        var receipt = new Change("R1", Kind.IN, 3, 10);
        adjustments.apply(scope, "operator", receipt);
        adjustments.apply(scope, "operator", new Change("R2", Kind.OUT, 2, 13));
        adjustments.apply(scope, "operator", receipt);
        assertThatThrownBy(() -> adjustments.apply(scope, "operator", new Change("R1", Kind.IN, 2, 11)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> adjustments.apply(scope, "operator", new Change("R3", Kind.COUNT, 3, 11)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> adjustments.apply(scope, "operator", new Change("R4", Kind.OUT, 1, 13)))
                .isInstanceOf(BusinessException.class);
        adjustments.apply(scope, "operator", new Change("R5", Kind.COUNT, 4, 11));
        assertThat(stock.find(t.merchant(), t.store(), t.sku())).contains(new StockBalance(4, 4));
        var rows = adjustments.history(scope, 0);
        assertThat(rows).extracting(StockAdjustments.Entry::reference).containsExactly("R5", "R2", "R1");
        assertThat(adjustments.history(scope, Long.parseLong(rows.get(1).id()))).hasSize(1);
    }

    @Test
    void opensAStoreBalanceOnlyOnceAndKeepsOtherStoresEmpty() {
        Tenant tenant = tenant("STOCK-A");
        long secondStore = merchants.registerStore(new StoreRegistrationCommand(tenant.merchant(), "S-2", "Branch")).id();

        assertThat(stock.find(tenant.merchant(), tenant.store(), tenant.sku())).isEmpty();

        assertThat(stock.open(tenant.merchant(), tenant.store(), tenant.sku(), 12)).isTrue();
        assertThat(stock.open(tenant.merchant(), tenant.store(), tenant.sku(), 99)).isFalse();
        assertThat(stock.find(tenant.merchant(), tenant.store(), tenant.sku()))
                .hasValueSatisfying(balance -> {
                    assertThat(balance).isEqualTo(new StockBalance(12, 0));
                    assertThat(balance.available()).isEqualTo(12);
                });

        assertThat(stock.find(tenant.merchant(), secondStore, tenant.sku())).isEmpty();
        catalog.updateSkuOffer(tenant.merchant(), tenant.sku(), new BigDecimal("10.00"), "KRW", false, 0);
        assertThat(stock.open(tenant.merchant(), secondStore, tenant.sku(), 0)).isTrue();
        assertThat(stock.find(tenant.merchant(), secondStore, tenant.sku())).contains(new StockBalance(0, 0));
    }

    @Test
    void rejectsCrossTenantReferencesInServiceAndDatabase() {
        Tenant first = tenant("STOCK-A");
        Tenant second = tenant("STOCK-B");

        assertThat(stock.open(first.merchant(), first.store(), second.sku(), 5)).isFalse();
        assertThat(stock.find(first.merchant(), first.store(), second.sku())).isEmpty();
        assertThatThrownBy(() -> stock.open(first.merchant(), second.store(), first.sku(), 5))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.STORE_NOT_FOUND);
        assertThatThrownBy(() -> insertBalance(first.merchant(), first.store(), second.sku(), 5, 0))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("fk_inventory_stock_balances_sku");
        assertThatThrownBy(() -> insertBalance(first.merchant(), second.store(), first.sku(), 5, 0))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("fk_inventory_stock_balances_store");
    }

    @Test
    void enforcesQuantityBoundsAndActiveMerchantStore() {
        Tenant tenant = tenant("STOCK-A");

        assertThatThrownBy(() -> stock.open(tenant.merchant(), tenant.store(), tenant.sku(), -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> insertBalance(tenant.merchant(), tenant.store(), tenant.sku(), 5, -1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_inventory_stock_balances_quantities");
        assertThatThrownBy(() -> insertBalance(tenant.merchant(), tenant.store(), tenant.sku(), 5, 6))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_inventory_stock_balances_quantities");

        jdbc.update("update stores set status = 'INACTIVE' where id = ?", tenant.store());
        assertThatThrownBy(() -> stock.open(tenant.merchant(), tenant.store(), tenant.sku(), 5))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.STORE_NOT_FOUND);

        jdbc.update("update stores set status = 'ACTIVE' where id = ?", tenant.store());
        assertThat(stock.open(tenant.merchant(), tenant.store(), tenant.sku(), 5)).isTrue();
        jdbc.update("update merchants set status = 'SUSPENDED' where id = ?", tenant.merchant());
        assertThatThrownBy(() -> stock.find(tenant.merchant(), tenant.store(), tenant.sku()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.STORE_NOT_FOUND);
    }

    @Test
    void openingRollsBackWithCallerTransaction() {
        Tenant tenant = tenant("STOCK-A");

        new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
            assertThat(stock.open(tenant.merchant(), tenant.store(), tenant.sku(), 5)).isTrue();
            transaction.setRollbackOnly();
        });

        assertThat(stock.find(tenant.merchant(), tenant.store(), tenant.sku())).isEmpty();
        assertThat(stock.open(tenant.merchant(), tenant.store(), tenant.sku(), 7)).isTrue();
    }

    @Test
    void concurrentOpenHasOneWinnerAndDoesNotOverwriteItsQuantity() throws Exception {
        Tenant tenant = tenant("STOCK-A");
        CountDownLatch start = new CountDownLatch(1);

        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                start.await();
                return stock.open(tenant.merchant(), tenant.store(), tenant.sku(), 5);
            });
            var second = workers.submit(() -> {
                start.await();
                return stock.open(tenant.merchant(), tenant.store(), tenant.sku(), 9);
            });
            start.countDown();

            boolean firstOpened = first.get(10, TimeUnit.SECONDS);
            boolean secondOpened = second.get(10, TimeUnit.SECONDS);

            assertThat(firstOpened).isNotEqualTo(secondOpened);
            assertThat(stock.find(tenant.merchant(), tenant.store(), tenant.sku()))
                    .contains(new StockBalance(firstOpened ? 5 : 9, 0));
        }
    }

    private void insertBalance(long merchant, long store, long sku, long onHand, long reserved) {
        jdbc.update("""
                insert into inventory_stock_balances (merchant_id, store_id, sku_id, on_hand, reserved)
                values (?, ?, ?, ?, ?)
                """, merchant, store, sku, onHand, reserved);
    }

    private Tenant tenant(String code) {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand(code, "Stock shop", "Asia/Seoul")).id();
        long store = merchants.registerStore(new StoreRegistrationCommand(merchant, "S-1", "Primary")).id();
        long product = catalog.registerProduct(merchant, "Shirt");
        long sku = catalog.registerSku(merchant, product, "SKU-1", new BigDecimal("10.00"), "KRW");
        return new Tenant(merchant, store, sku);
    }

    private record Tenant(long merchant, long store, long sku) {
    }
}
