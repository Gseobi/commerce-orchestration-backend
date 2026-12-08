package io.github.gseobi.commerce.orchestration.inventory.service;

import io.github.gseobi.commerce.orchestration.catalog.api.CatalogSkuOwnership;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderStoreAccess;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
class TenantStockBalanceService implements TenantStockBalances {

    private final OrderStoreAccess stores;
    private final CatalogSkuOwnership catalog;
    private final JdbcClient jdbc;

    @Override
    public boolean open(long merchantId, long storeId, long skuId, long initialOnHand) {
        if (initialOnHand < 0) {
            throw new IllegalArgumentException("Initial on-hand quantity must be non-negative");
        }
        validateScope(merchantId, storeId, skuId);
        stores.lockActiveStore(merchantId, storeId);
        if (!catalog.lockOwnedSku(merchantId, skuId)) {
            return false;
        }
        return jdbc.sql("""
                insert into inventory_stock_balances (merchant_id, store_id, sku_id, on_hand)
                values (:merchantId, :storeId, :skuId, :initialOnHand)
                on conflict (merchant_id, store_id, sku_id) do nothing
                """)
                .param("merchantId", merchantId)
                .param("storeId", storeId)
                .param("skuId", skuId)
                .param("initialOnHand", initialOnHand)
                .update() == 1;
    }

    @Override
    public Optional<StockBalance> find(long merchantId, long storeId, long skuId) {
        validateScope(merchantId, storeId, skuId);
        stores.lockActiveStore(merchantId, storeId);
        return jdbc.sql("""
                select on_hand, reserved from inventory_stock_balances
                where merchant_id = :merchantId and store_id = :storeId and sku_id = :skuId
                """)
                .param("merchantId", merchantId)
                .param("storeId", storeId)
                .param("skuId", skuId)
                .query((row, index) -> new StockBalance(row.getLong("on_hand"), row.getLong("reserved")))
                .optional();
    }

    private static void validateScope(long merchantId, long storeId, long skuId) {
        if (merchantId <= 0 || storeId <= 0 || skuId <= 0) {
            throw new IllegalArgumentException("Stock scope identifiers must be positive");
        }
    }
}
