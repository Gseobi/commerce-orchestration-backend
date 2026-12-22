package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.catalog.api.CatalogOrderRead;
import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
class TenantCatalogSkuIntegrationTest extends TestcontainersIntegrationSupport {

    private static final BigDecimal PRICE = new BigDecimal("15.20");

    @Autowired
    private TenantCatalogApplication catalog;

    @Autowired
    private CatalogOrderRead orderRead;

    @Autowired
    private MerchantApplication merchants;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void firstSkuOptionsAppearInSearchAndDuplicateSetsAreRejected() {
        long owner = merchant("options-list");
        var options = Map.of("색상", "검정", "Size", "L");
        var ids = catalog.createProduct(owner, "Jacket", "BLACK-L", PRICE, "KRW", options);
        var row = catalog.search(owner, "Jacket", 0).items().getFirst();
        assertThat(row.options()).isEqualTo(options);
        assertThat(row.skuId()).isEqualTo(ids.skuId());
        assertThatThrownBy(() -> catalog.registerSku(owner, Long.parseLong(ids.productId()), "OTHER", PRICE,
                "KRW", options)).isInstanceOf(BusinessException.class);
    }

    @Test
    void searchIsTenantScopedLiteralAndPaged() {
        long owner = merchant("catalog-search");
        long other = merchant("catalog-other");
        for (int i = 0; i < 21; i++) {
            long product = catalog.registerProduct(owner, "Blue Shirt " + i);
            catalog.registerSku(owner, product, "BLUE-" + i, PRICE, "KRW");
        }
        var first = catalog.search(owner, "shirt", 0);
        assertThat(first.items()).hasSize(20);
        assertThat(first.next()).isEqualTo(first.items().getLast().skuId());
        var last = catalog.search(owner, "blue-", Long.parseLong(first.next()));
        assertThat(last.items()).extracting(TenantCatalogApplication.Item::code).containsExactly("BLUE-20");
        assertThat(last.next()).isNull();
        assertThat(catalog.search(other, "", 0).items()).isEmpty();
        assertThat(catalog.search(owner, "%", 0).items()).isEmpty();
    }

    @Test
    void optionsAreUniquePerProductImmutableAndMerchantScoped() {
        long merchant = merchant("first"), other = merchant("other");
        long shirt = catalog.registerProduct(merchant, "Shirt");
        var options = Map.of("색상", "파랑", "size", "M");
        long sku = catalog.registerSku(merchant, shirt, "A", PRICE, "KRW", options);
        assertThat(catalog.skuOptions(merchant, sku)).isEqualTo(options);
        assertThatThrownBy(() -> catalog.registerSku(merchant, shirt, "B", PRICE, "KRW",
                Map.of("size ", "M", "색상", " 파랑"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> catalog.skuOptions(other, sku)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> catalog.registerSku(merchant, shirt, "C", PRICE, "KRW",
                Map.of("size", "M", " size", "L"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jdbc.update("update catalog_skus set options = '{}' where id = ?", sku))
                .isInstanceOf(DataIntegrityViolationException.class);
        long coat = catalog.registerProduct(merchant, "Coat");
        assertThat(catalog.registerSku(merchant, coat, "B", PRICE, "KRW", options)).isPositive();
        long legacy = catalog.registerSku(merchant, shirt, "C", PRICE, "KRW");
        assertThat(catalog.skuOptions(merchant, legacy)).isEmpty();
    }

    @Test
    void skuCodesAndProductReferencesAreScopedToMerchant() {
        long first = merchant("catalog-one");
        long second = merchant("catalog-two");
        long firstProduct = catalog.registerProduct(first, "Shirt");
        long secondProduct = catalog.registerProduct(second, "Coat");

        long firstSku = catalog.registerSku(first, firstProduct, "SKU-1", PRICE, "KRW");
        long secondSku = catalog.registerSku(second, secondProduct, "SKU-1", PRICE, "KRW");

        assertThat(firstSku).isNotEqualTo(secondSku);
        assertThatThrownBy(() -> catalog.registerSku(first, firstProduct, "SKU-1", PRICE, "KRW"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("SKU code already exists");
        assertThatThrownBy(() -> catalog.registerSku(second, firstProduct, "SKU-2", PRICE, "KRW"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Catalog product is unavailable");
        assertThatThrownBy(() -> jdbc.update("""
                insert into catalog_skus (merchant_id, product_id, sku_code, unit_price, currency)
                values (?, ?, 'SKU-2', ?, 'KRW')
                """, second, firstProduct, PRICE)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> catalog.updateSkuOffer(second, firstSku, PRICE, "KRW", false, 0))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Catalog SKU is unavailable");
        assertThatThrownBy(() -> snapshot(second, firstSku)).isInstanceOf(BusinessException.class)
                .hasMessage("Catalog SKU is unavailable");
    }

    @Test
    void offerValidationRejectsRoundingAndInvalidCodes() {
        long merchant = merchant("catalog-offer");
        long product = catalog.registerProduct(merchant, "Shirt");

        assertThatThrownBy(() -> catalog.registerSku(merchant, product, "lowercase-1", PRICE, "KRW"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.registerSku(merchant, product, "SKU-1", PRICE, "krw"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.registerSku(merchant, product, "SKU-1", new BigDecimal("0.001"), "KRW"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.registerSku(merchant, product, "SKU-1", new BigDecimal("10000000000000000"), "KRW"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("select count(*) from catalog_skus", Integer.class)).isZero();
    }

    @Test
    void onlyOneConcurrentEditorCanReplaceTheSameVersion() throws Exception {
        long merchant = merchant("catalog-race");
        long sku = catalog.registerSku(merchant, catalog.registerProduct(merchant, "Shirt"), "RACE", PRICE, "KRW");
        var gate = new java.util.concurrent.CyclicBarrier(2);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var edits = new java.util.ArrayList<java.util.concurrent.Future<BigDecimal>>();
            for (String value : java.util.List.of("17.00", "23.00")) {
                edits.add(pool.submit(() -> {
                    var price = new BigDecimal(value);
                    long version = catalog.offer(merchant, sku).version();
                    gate.await(10, java.util.concurrent.TimeUnit.SECONDS);
                    try {
                        catalog.updateSkuOffer(merchant, sku, price, "KRW", true, version);
                        return price;
                    } catch (BusinessException conflict) {
                        assertThat(conflict.getErrorCode()).isEqualTo(ErrorCode.SKU_OFFER_CONFLICT);
                        return null;
                    }
                }));
            }
            var winners = new java.util.ArrayList<BigDecimal>();
            for (var edit : edits) {
                var price = edit.get(15, java.util.concurrent.TimeUnit.SECONDS);
                if (price != null) {
                    winners.add(price);
                }
            }
            var current = catalog.offer(merchant, sku);
            assertThat(current.version()).isOne();
            assertThat(winners).containsExactly(current.unitPrice());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void snapshotHoldsOfferThroughCallerTransactionAndExcludesInactiveSkus() {
        long merchant = merchant("catalog-lock");
        long product = catalog.registerProduct(merchant, "Shirt");
        long sku = catalog.registerSku(merchant, product, "SKU-LOCK", PRICE, "KRW");
        BigDecimal changedPrice = new BigDecimal("17.00");

        assertThatThrownBy(() -> orderRead.lockSellableSku(merchant, sku))
                .isInstanceOf(IllegalTransactionStateException.class);

        var outer = new TransactionTemplate(transactionManager);
        var concurrent = new TransactionTemplate(transactionManager);
        concurrent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        outer.executeWithoutResult(transaction -> {
            assertThat(orderRead.lockSellableSku(merchant, sku))
                    .isEqualTo(new CatalogOrderRead.SkuSnapshot(sku, "SKU-LOCK", "Shirt", PRICE, "KRW"));

            assertThatThrownBy(() -> concurrent.executeWithoutResult(attempt -> {
                jdbc.execute("set local lock_timeout = '250ms'");
                catalog.updateSkuOffer(merchant, sku, changedPrice, "KRW", true, 0);
            })).hasRootCauseInstanceOf(SQLException.class)
                    .rootCause().satisfies(error -> assertThat(((SQLException) error).getSQLState()).isEqualTo("55P03"));
        });

        catalog.updateSkuOffer(merchant, sku, changedPrice, "KRW", true, 0);
        assertThat(snapshot(merchant, sku).unitPrice()).isEqualByComparingTo(changedPrice);

        catalog.updateSkuOffer(merchant, sku, changedPrice, "KRW", false, 1);
        assertThatThrownBy(() -> snapshot(merchant, sku)).isInstanceOf(BusinessException.class)
                .hasMessage("Catalog SKU is unavailable");
        assertThatThrownBy(() -> catalog.registerSku(merchant, product, "SKU-LOCK", PRICE, "KRW"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("SKU code already exists");
    }

    @Test
    void suspendedMerchantCannotWriteOrReadCatalogOffers() {
        long merchant = merchant("catalog-suspended");
        long product = catalog.registerProduct(merchant, "Shirt");
        long sku = catalog.registerSku(merchant, product, "SKU-1", PRICE, "KRW");
        jdbc.update("update merchants set status = 'SUSPENDED' where id = ?", merchant);

        assertThatThrownBy(() -> catalog.registerProduct(merchant, "Coat"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.MERCHANT_NOT_FOUND);
        assertThatThrownBy(() -> snapshot(merchant, sku))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.MERCHANT_NOT_FOUND);
    }

    private CatalogOrderRead.SkuSnapshot snapshot(long merchantId, long skuId) {
        return new TransactionTemplate(transactionManager)
                .execute(transaction -> orderRead.lockSellableSku(merchantId, skuId));
    }

    private long merchant(String code) {
        return merchants.registerMerchant(new MerchantRegistrationCommand(code, "Catalog shop", "Asia/Seoul")).id();
    }
}
