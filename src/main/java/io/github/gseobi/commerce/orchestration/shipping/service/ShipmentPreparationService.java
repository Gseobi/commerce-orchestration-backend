package io.github.gseobi.commerce.orchestration.shipping.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantAccessApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.order.api.DispatchableOrders;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentPreparation;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class ShipmentPreparationService implements ShipmentPreparation {
    private final MerchantAccessApplication access;
    private final DispatchableOrders orders;
    private final JdbcTemplate jdbc;

    @Override
    @Transactional
    public Prepared prepare(long merchantId, String trustedActor, long orderId, UUID requestId) {
        var actor = access.authorize(merchantId, trustedActor, MerchantPermission.WRITE);
        if (requestId == null || orderId <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        var allocation = orders.lock(merchantId, orderId);
        var inserted = jdbc.query("""
                insert into tenant_shipments(merchant_id, order_id, store_id, request_id, prepared_by)
                values (?, ?, ?, ?, ?) on conflict do nothing returning id
                """, (rs, row) -> rs.getLong(1), merchantId, orderId, allocation.storeId(), requestId, actor.actorId());
        if (inserted.isEmpty()) {
            return jdbc.query("""
                    select s.id, p.id from tenant_shipments s join tenant_parcels p
                        on p.merchant_id = s.merchant_id and p.order_id = s.order_id and p.shipment_id = s.id
                    where s.merchant_id = ? and s.order_id = ? and s.request_id = ? and s.status = 'PREPARED' for share of s
                    """, (rs, row) -> new Prepared(rs.getLong(1), rs.getLong(2)), merchantId, orderId, requestId)
                    .stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.INVALID_ORDER_STATE));
        }
        long shipment = inserted.getFirst();
        long parcel = jdbc.queryForObject("""
                insert into tenant_parcels(merchant_id, order_id, shipment_id) values (?, ?, ?) returning id
                """, Long.class, merchantId, orderId, shipment);
        allocation.quantities().forEach((sku, quantity) -> jdbc.update("""
                insert into tenant_parcel_lines(merchant_id, order_id, parcel_id, sku_id, quantity)
                values (?, ?, ?, ?, ?)
                """, merchantId, orderId, parcel, sku, quantity));
        return new Prepared(shipment, parcel);
    }

    @Override
    @Transactional
    public RedispatchCheck checkRedispatch(long merchantId, String trustedActor, long orderId, long shipmentId) {
        access.authorize(merchantId, trustedActor, MerchantPermission.WRITE);
        var allocation = orders.lock(merchantId, orderId);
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

    @Override
    @Transactional(readOnly = true)
    public Optional<Status> status(long merchantId, String trustedActor, long shipmentId) {
        access.authorize(merchantId, trustedActor, MerchantPermission.READ);
        return jdbc.query("select status from tenant_shipments where merchant_id = ? and id = ?",
                (rs, row) -> Status.valueOf(rs.getString(1)), merchantId, shipmentId).stream().findFirst();
    }

    @Override
    @Transactional
    public boolean cancel(long merchantId, String trustedActor, long shipmentId, UUID cancellationId) {
        var actor = access.authorize(merchantId, trustedActor, MerchantPermission.WRITE);
        if (shipmentId <= 0 || cancellationId == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        int changed = jdbc.update("""
                update tenant_shipments set status = 'CANCELLED', cancelled_by = ?,
                    cancelled_at = statement_timestamp(), cancellation_id = ?
                where merchant_id = ? and id = ? and status = 'PREPARED'
                """, actor.actorId(), cancellationId, merchantId, shipmentId);
        return changed == 1 || Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from tenant_shipments where merchant_id = ? and id = ?
                    and status = 'CANCELLED' and cancellation_id = ?)
                """, Boolean.class, merchantId, shipmentId, cancellationId));
    }
}
