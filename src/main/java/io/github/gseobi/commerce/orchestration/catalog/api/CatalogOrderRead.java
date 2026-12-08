package io.github.gseobi.commerce.orchestration.catalog.api;

import java.math.BigDecimal;

/** Catalog snapshots for trusted order writers. */
public interface CatalogOrderRead {

    /** Requires a writable caller transaction and holds the price and sale state through its completion. */
    SkuSnapshot lockSellableSku(long merchantId, long skuId);

    record SkuSnapshot(long skuId, String skuCode, String productName, BigDecimal unitPrice, String currency) {
    }
}
