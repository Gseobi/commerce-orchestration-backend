package io.github.gseobi.commerce.orchestration.shipping.service;

import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Carrier;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Inquiry;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Payment;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchEvidenceReader.Snapshot;
import io.github.gseobi.commerce.orchestration.shipping.api.RedispatchReview.Result;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class RedispatchEvidence {
    private final ObjectProvider<RedispatchEvidenceReader> readers;

    Snapshot read(Inquiry inquiry) {
        var reader = readers.getIfUnique();
        if (reader == null) {
            return null;
        }
        try {
            return reader.read(inquiry);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    Result evaluate(Inquiry inquiry, Snapshot snapshot) {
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
}
