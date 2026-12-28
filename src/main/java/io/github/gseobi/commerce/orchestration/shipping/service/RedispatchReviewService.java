package io.github.gseobi.commerce.orchestration.shipping.service;

import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Inquiry;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchReview;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentPreparation;
import io.github.gseobi.commerce.orchestration.shipping.api.ShipmentPreparation.RedispatchCheck;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class RedispatchReviewService implements RedispatchReview {
    private final ShipmentPreparation preparation;
    private final RedispatchEvidence evidence;

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Result assess(long merchantId, String trustedActor, long orderId, long cancelledShipmentId) {
        var inquiry = new Inquiry(merchantId, orderId, cancelledShipmentId, UUID.randomUUID());
        if (!candidate(inquiry, trustedActor)) {
            return Result.BLOCKED;
        }
        var snapshot = evidence.read(inquiry);
        // The lookup held no order locks. Recheck access, cancellation and stock in a fresh transaction.
        if (!candidate(inquiry, trustedActor)) {
            return Result.BLOCKED;
        }
        return evidence.evaluate(inquiry, snapshot);
    }

    private boolean candidate(Inquiry inquiry, String actor) {
        return preparation.checkRedispatch(inquiry.merchantId(), actor, inquiry.orderId(), inquiry.shipmentId())
                == RedispatchCheck.EXTERNAL_VERIFICATION_REQUIRED;
    }
}
