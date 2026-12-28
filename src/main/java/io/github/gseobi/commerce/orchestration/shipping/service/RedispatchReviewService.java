package io.github.gseobi.commerce.orchestration.shipping.service;

import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Carrier;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Inquiry;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Payment;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Snapshot;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchReview;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentPreparation;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentPreparation.RedispatchCheck;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class RedispatchReviewService implements RedispatchReview {
    private final ShipmentPreparation preparation;
    private final ObjectProvider<RedispatchEvidenceReader> readers;

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Result assess(long merchantId, String trustedActor, long orderId, long cancelledShipmentId) {
        var inquiry = new Inquiry(merchantId, orderId, cancelledShipmentId, UUID.randomUUID());
        if (!candidate(inquiry, trustedActor)) {
            return Result.BLOCKED;
        }
        var reader = readers.getIfUnique();
        if (reader == null) {
            return Result.MANUAL_REVIEW;
        }
        Snapshot snapshot;
        try {
            snapshot = reader.read(inquiry);
        } catch (RuntimeException unavailable) {
            return Result.MANUAL_REVIEW;
        }
        // The lookup held no order locks. Recheck access, cancellation and stock in a fresh transaction.
        if (!candidate(inquiry, trustedActor)) {
            return Result.BLOCKED;
        }
        if (snapshot == null || !inquiry.equals(snapshot.binding()) || snapshot.validUntil() == null
                || !Instant.now().isBefore(snapshot.validUntil())) {
            return Result.MANUAL_REVIEW;
        }
        if (snapshot.payment() == Payment.REFUNDED_OR_REVERSED || snapshot.carrier() == Carrier.ACCEPTED) {
            return Result.BLOCKED;
        }
        return snapshot.payment() == Payment.APPROVED_UNREFUNDED && snapshot.carrier() == Carrier.NOT_ACCEPTED
                ? Result.ELIGIBLE_FOR_APPROVAL : Result.MANUAL_REVIEW;
    }

    private boolean candidate(Inquiry inquiry, String actor) {
        return preparation.checkRedispatch(inquiry.merchantId(), actor, inquiry.orderId(), inquiry.shipmentId())
                == RedispatchCheck.EXTERNAL_VERIFICATION_REQUIRED;
    }
}
