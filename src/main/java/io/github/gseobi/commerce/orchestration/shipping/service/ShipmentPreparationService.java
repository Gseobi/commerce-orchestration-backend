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
    private final ShipmentParcels parcels;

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
                    where s.merchant_id = ? and s.order_id = ? and s.request_id = ?
                        and s.previous_shipment_id is null and s.status = 'PREPARED' for share of s
                    """, (rs, row) -> new Prepared(rs.getLong(1), rs.getLong(2)), merchantId, orderId, requestId)
                    .stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.INVALID_ORDER_STATE));
        }
        return parcels.pack(merchantId, orderId, inserted.getFirst(), allocation);
    }

    @Override
    @Transactional
    public RedispatchCheck checkRedispatch(long merchantId, String trustedActor, long orderId, long shipmentId) {
        access.authorize(merchantId, trustedActor, MerchantPermission.WRITE);
        var allocation = orders.lock(merchantId, orderId);
        return parcels.check(merchantId, orderId, shipmentId, allocation);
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
    public boolean advance(long merchantId, String trustedActor, long orderId, long shipmentId, Status target) {
        var actor = access.authorize(merchantId, trustedActor, MerchantPermission.WRITE);
        if (orderId <= 0 || shipmentId <= 0 || (target != Status.IN_TRANSIT && target != Status.DELIVERED)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        String transition = target == Status.IN_TRANSIT ? """
                update tenant_shipments set status = 'IN_TRANSIT', dispatched_by = ?
                where merchant_id = ? and order_id = ? and id = ? and status = 'PREPARED'
                """ : """
                update tenant_shipments set status = 'DELIVERED', delivered_by = ?
                where merchant_id = ? and order_id = ? and id = ? and status = 'IN_TRANSIT'
                """;
        int changed = jdbc.update(transition, actor.actorId(), merchantId, orderId, shipmentId);
        return changed == 1 || Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from tenant_shipments
                    where merchant_id = ? and order_id = ? and id = ? and status = ?)
                """, Boolean.class, merchantId, orderId, shipmentId, target.name()));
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
