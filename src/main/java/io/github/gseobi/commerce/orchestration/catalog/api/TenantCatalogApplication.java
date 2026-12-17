package io.github.gseobi.commerce.orchestration.catalog.api;

import java.math.BigDecimal;
import java.util.Map;

/** The caller supplies an authorized merchant scope. Only offer management is exposed over HTTP. */
public interface TenantCatalogApplication {

    long registerProduct(long merchantId, String name);

    long registerSku(long merchantId, long productId, String skuCode, BigDecimal unitPrice, String currency);

    long registerSku(long merchantId, long productId, String skuCode, BigDecimal unitPrice, String currency,
            Map<String, String> options);

    Map<String, String> skuOptions(long merchantId, long skuId);

    record Offer(BigDecimal unitPrice, String currency, boolean sellable, long version) {}

    Offer offer(long merchantId, long skuId);

    void updateSkuOffer(long merchantId, long skuId, BigDecimal unitPrice, String currency, boolean sellable, long expectedVersion);
}
