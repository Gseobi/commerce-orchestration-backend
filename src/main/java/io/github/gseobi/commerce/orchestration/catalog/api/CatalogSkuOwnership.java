package io.github.gseobi.commerce.orchestration.catalog.api;

/** Internal existence check for callers that hold an authorized merchant scope and transaction. */
public interface CatalogSkuOwnership {

    /** Confirms and holds the SKU identity until the transaction ends, independent of sellability. */
    boolean lockOwnedSku(long merchantId, long skuId);
}
