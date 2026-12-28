package io.github.gseobi.commerce.orchestration.shipping.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantAccessApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.order.api.DispatchableOrders;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchCommand;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Inquiry;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Snapshot;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchReview.Result;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentPreparation.Prepared;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentPreparation.RedispatchCheck;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

@Service
@RequiredArgsConstructor
class RedispatchCommandService implements RedispatchCommand {
    private final MerchantAccessApplication access;
    private final DispatchableOrders orders;
    private final ShipmentParcels parcels;
    private final RedispatchEvidence evidence;
    private final TransactionOperations transactions;
    private final JdbcTemplate jdbc;

    private record Request(Inquiry inquiry, String actor, UUID key, String reason) {}

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Prepared redispatch(long merchantId, String trustedActor, long orderId,
            long cancelledShipmentId, UUID requestId, String reason) {
        if (requestId == null || orderId <= 0 || cancelledShipmentId <= 0 || reason == null
                || reason.isBlank() || reason.length() > 200 || reason.chars().anyMatch(Character::isISOControl)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        var inquiry = new Inquiry(merchantId, orderId, cancelledShipmentId, UUID.randomUUID());
        var request = new Request(inquiry, trustedActor, requestId, reason.strip());
        var replay = transactions.execute(tx -> checkOrCreate(request, Optional.empty()));
        if (replay.isPresent()) {
            return replay.get();
        }

        // No external read while holding a database lock. A concurrent winner may now exist.
        var snapshot = evidence.read(inquiry);
        return transactions.execute(tx -> checkOrCreate(request, Optional.ofNullable(snapshot)))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_ORDER_STATE));
    }

    private Optional<Prepared> checkOrCreate(Request request, Optional<Snapshot> evidenceResult) {
        var scope = request.inquiry();
        var actor = access.authorize(scope.merchantId(), request.actor(), MerchantPermission.WRITE);
        var allocation = orders.lock(scope.merchantId(), scope.orderId());
        var previous = replay(request, actor.actorId());
        if (previous.isPresent()) {
            return previous;
        }
        if (parcels.check(scope.merchantId(), scope.orderId(), scope.shipmentId(), allocation)
                != RedispatchCheck.EXTERNAL_VERIFICATION_REQUIRED) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
        }
        if (evidenceResult.isEmpty()) {
            return Optional.empty();
        }
        var snapshot = evidenceResult.get();
        if (evidence.evaluate(scope, snapshot) != Result.ELIGIBLE_FOR_APPROVAL) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
        }
        long shipment = jdbc.query("""
                insert into tenant_shipments(merchant_id, order_id, store_id, request_id, prepared_by,
                    previous_shipment_id, redispatch_reason, evidence_id, evidence_valid_until)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing returning id
                """, (rs, row) -> rs.getLong(1), scope.merchantId(), scope.orderId(), allocation.storeId(),
                request.key(), actor.actorId(), scope.shipmentId(), request.reason(), scope.challenge(),
                snapshot.validUntil().atOffset(ZoneOffset.UTC)).stream().findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_ORDER_STATE));
        return Optional.of(parcels.pack(scope.merchantId(), scope.orderId(), shipment, allocation));
    }

    private Optional<Prepared> replay(Request request, String actor) {
        var scope = request.inquiry();
        return jdbc.query("""
                select s.id, p.id, s.order_id = ? and s.previous_shipment_id = ?
                    and s.prepared_by = ? and s.redispatch_reason = ? as matches_request
                from tenant_shipments s join tenant_parcels p
                    on p.merchant_id = s.merchant_id and p.order_id = s.order_id and p.shipment_id = s.id
                where s.merchant_id = ? and s.request_id = ?
                """, (rs, row) -> {
            if (!rs.getBoolean("matches_request")) {
                throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
            }
            return new Prepared(rs.getLong(1), rs.getLong(2));
        }, scope.orderId(), scope.shipmentId(), actor, request.reason(), scope.merchantId(), request.key())
                .stream().findFirst();
    }
}
