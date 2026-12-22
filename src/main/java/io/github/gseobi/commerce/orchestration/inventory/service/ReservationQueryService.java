package io.github.gseobi.commerce.orchestration.inventory.service;

import io.github.gseobi.commerce.orchestration.inventory.api.ReservationQuery;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class ReservationQueryService implements ReservationQuery {
    private final JdbcClient jdbc;

    @Override
    public List<Item> find(long merchantId, long orderId) {
        return jdbc.sql("""
                select i.store_id, i.sku_id, i.quantity, b.status
                from inventory_reservation_items i
                join inventory_reservation_batches b using (merchant_id, order_id, store_id)
                where i.merchant_id = :merchant and i.order_id = :orderId
                order by i.sku_id
                """).param("merchant", merchantId).param("orderId", orderId)
                .query((rs, index) -> new Item(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4)))
                .list();
    }
}
