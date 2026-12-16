package io.github.gseobi.commerce.orchestration.order.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.CommittedInventory;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderStoreAccess;
import io.github.gseobi.commerce.orchestration.order.api.DispatchableOrders;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class DispatchableOrderQuery implements DispatchableOrders {
    private final JdbcTemplate jdbc;
    private final OrderStoreAccess stores;
    private final CommittedInventory inventory;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Allocation lock(long merchantId, long orderId) {
        long store = jdbc.query("""
                select store_id from orders where ownership_mode = 'TENANT' and merchant_id = ?
                    and id = ? and status = 'PAID' for update
                """, (rs, row) -> rs.getLong(1), merchantId, orderId).stream().findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_ORDER_STATE));
        stores.lockActiveStore(merchantId, store);
        Map<Long, Integer> lines = new HashMap<>();
        jdbc.query("""
                select sku_id, quantity from tenant_order_lines where merchant_id = ? and order_id = ?
                order by sku_id for share
                """, rs -> { lines.put(rs.getLong(1), rs.getInt(2)); }, merchantId, orderId);
        if (lines.isEmpty() || !lines.equals(inventory.lockedQuantities(merchantId, store, orderId))) {
            throw new BusinessException(ErrorCode.INVALID_STOCK_RESERVATION);
        }
        return new Allocation(store, Map.copyOf(lines));
    }
}
