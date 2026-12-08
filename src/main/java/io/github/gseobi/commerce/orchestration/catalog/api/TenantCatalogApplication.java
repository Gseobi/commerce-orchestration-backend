package io.github.gseobi.commerce.orchestration.catalog.api;

import java.math.BigDecimal;

/** The caller supplies an authorized merchant scope. This contract has no HTTP adapter. */
public interface TenantCatalogApplication {

    long registerProduct(long merchantId, String name);

    long registerSku(long merchantId, long productId, String skuCode, BigDecimal unitPrice, String currency);

    void updateSkuOffer(long merchantId, long skuId, BigDecimal unitPrice, String currency, boolean sellable);
}
