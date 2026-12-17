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
