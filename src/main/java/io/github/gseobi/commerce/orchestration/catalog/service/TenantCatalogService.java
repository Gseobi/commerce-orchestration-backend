package io.github.gseobi.commerce.orchestration.catalog.service;

import io.github.gseobi.commerce.orchestration.catalog.api.CatalogOrderRead;
import io.github.gseobi.commerce.orchestration.catalog.api.CatalogSkuOwnership;
import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.ActiveMerchantAccess;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
class TenantCatalogService implements TenantCatalogApplication, CatalogOrderRead, CatalogSkuOwnership {

    private final ActiveMerchantAccess merchants;
    private final JdbcClient jdbc;

    @Override
    public long registerProduct(long merchantId, String name) {
        if (name == null || name.isBlank() || name.strip().length() > 120 || name.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Product name must contain 1 to 120 characters");
        }
        merchants.lockActiveMerchant(merchantId);
        return jdbc.sql("""
                insert into catalog_products (merchant_id, name) values (:merchantId, :name) returning id
                """)
                .param("merchantId", merchantId)
                .param("name", name.strip())
                .query(Long.class)
                .single();
    }

    @Override
    public long registerSku(long merchantId, long productId, String skuCode, BigDecimal unitPrice, String currency) {
        if (skuCode == null || !skuCode.matches("[A-Z0-9-]{1,64}")) {
            throw new IllegalArgumentException("SKU code must contain 1 to 64 uppercase letters, digits, or hyphens");
        }
        validateOffer(unitPrice, currency);
        merchants.lockActiveMerchant(merchantId);

        var product = jdbc.sql("""
                select id from catalog_products where merchant_id = :merchantId and id = :productId for share
                """)
                .param("merchantId", merchantId)
                .param("productId", productId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST, "Catalog product is unavailable"));

        return jdbc.sql("""
                insert into catalog_skus (merchant_id, product_id, sku_code, unit_price, currency)
                values (:merchantId, :productId, :skuCode, :unitPrice, :currency)
                on conflict (merchant_id, sku_code) do nothing
                returning id
                """)
                .param("merchantId", merchantId)
                .param("productId", product)
                .param("skuCode", skuCode)
                .param("unitPrice", unitPrice)
                .param("currency", currency)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST, "SKU code already exists"));
    }

    @Override
    public void updateSkuOffer(long merchantId, long skuId, BigDecimal unitPrice, String currency, boolean sellable) {
        validateOffer(unitPrice, currency);
        merchants.lockActiveMerchant(merchantId);

        int updated = jdbc.sql("""
                update catalog_skus set unit_price = :unitPrice, currency = :currency, sellable = :sellable
                where merchant_id = :merchantId and id = :skuId
                """)
                .param("unitPrice", unitPrice)
                .param("currency", currency)
                .param("sellable", sellable)
                .param("merchantId", merchantId)
                .param("skuId", skuId)
                .update();
        if (updated == 0) {
            throw unavailableSku();
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public SkuSnapshot lockSellableSku(long merchantId, long skuId) {
        merchants.lockActiveMerchant(merchantId);
        return jdbc.sql("""
                select s.id, s.sku_code, p.name, s.unit_price, s.currency
                from catalog_skus s
                join catalog_products p on p.merchant_id = s.merchant_id and p.id = s.product_id
                where s.merchant_id = :merchantId and s.id = :skuId and s.sellable
                for share of p, s
                """)
                .param("merchantId", merchantId)
                .param("skuId", skuId)
                .query((row, index) -> new SkuSnapshot(row.getLong("id"), row.getString("sku_code"),
                        row.getString("name"), row.getBigDecimal("unit_price"), row.getString("currency")))
                .optional()
                .orElseThrow(TenantCatalogService::unavailableSku);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockOwnedSku(long merchantId, long skuId) {
        return jdbc.sql("""
                select id from catalog_skus
                where merchant_id = :merchantId and id = :skuId
                for key share
                """)
                .param("merchantId", merchantId)
                .param("skuId", skuId)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    private static void validateOffer(BigDecimal unitPrice, String currency) {
        if (unitPrice == null || unitPrice.signum() <= 0 || unitPrice.scale() > 2
                || (long) unitPrice.precision() - unitPrice.scale() > 16) {
            throw new IllegalArgumentException("Unit price must fit positive numeric(18,2)");
        }
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("Currency must contain three uppercase letters");
        }
    }

    private static BusinessException unavailableSku() {
        return new BusinessException(ErrorCode.BAD_REQUEST, "Catalog SKU is unavailable");
    }
}
