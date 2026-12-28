package io.github.gseobi.commerce.orchestration.shipping.service;

import io.github.gseobi.commerce.orchestration.order.api.DispatchableOrders.Allocation;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentPreparation.Prepared;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentPreparation.RedispatchCheck;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Called only while holding the order and allocation locks. */
@Component
@RequiredArgsConstructor
class ShipmentParcels {
    private final JdbcTemplate jdbc;

    Prepared pack(long merchantId, long orderId, long shipment, Allocation allocation) {
        long parcel = jdbc.queryForObject("""
                insert into tenant_parcels(merchant_id, order_id, shipment_id) values (?, ?, ?) returning id
                """, Long.class, merchantId, orderId, shipment);
        allocation.quantities().forEach((sku, quantity) -> jdbc.update("""
                insert into tenant_parcel_lines(merchant_id, order_id, parcel_id, sku_id, quantity)
                values (?, ?, ?, ?, ?)
                """, merchantId, orderId, parcel, sku, quantity));
        return new Prepared(shipment, parcel);
    }

    RedispatchCheck check(long merchantId, long orderId, long shipmentId, Allocation allocation) {
        var parcel = jdbc.query("""
                select p.id from tenant_shipments s join tenant_parcels p
                    on p.merchant_id = s.merchant_id and p.order_id = s.order_id and p.shipment_id = s.id
                where s.merchant_id = ? and s.order_id = ? and s.id = ? and s.store_id = ?
                    and s.status = 'CANCELLED'
                    and not exists (select 1 from tenant_shipments newer
                        where newer.merchant_id = s.merchant_id and newer.order_id = s.order_id
                            and (newer.id > s.id or newer.status <> 'CANCELLED'))
                for share of s, p
                """, (rs, row) -> rs.getLong(1), merchantId, orderId, shipmentId, allocation.storeId())
                .stream().findFirst();
        if (parcel.isEmpty()) {
            return RedispatchCheck.BLOCKED;
        }
        var packed = new java.util.HashMap<Long, Integer>();
        jdbc.query("""
                select sku_id, quantity from tenant_parcel_lines
                where merchant_id = ? and order_id = ? and parcel_id = ? order by sku_id for share
                """, rs -> { packed.put(rs.getLong(1), rs.getInt(2)); }, merchantId, orderId, parcel.get());
        return packed.equals(allocation.quantities())
                ? RedispatchCheck.EXTERNAL_VERIFICATION_REQUIRED : RedispatchCheck.BLOCKED;
    }
}
