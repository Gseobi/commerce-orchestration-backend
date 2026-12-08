package io.github.gseobi.commerce.orchestration.orchestration.service;

import io.github.gseobi.commerce.orchestration.audit.api.TenantOrderAuditRecorder;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderPaymentTransition;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderQuery;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementOutbox;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalRecords;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.Candidate;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.DefinitiveFailure;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.Evidence;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
class TenantPaymentApproval {

    private final TenantOrderQuery orders;
    private final TenantOrderPaymentTransition orderTransition;
    private final TenantPaymentApprovalRecords payments;
    private final ObjectProvider<TenantPaymentApprovalVerifier> verifiers;
    private final TenantOrderAuditRecorder audit;
    private final TenantSettlementOutbox outbox;
    private final TransactionTemplate transactions;

    enum Resolution {
        APPROVED, DEFINITIVE_FAILURE, UNRESOLVED
    }

    @Transactional(propagation = Propagation.NEVER)
    public void confirm(Long merchantId, Long orderId, long paymentId) {
        Candidate candidate = candidate(merchantId, orderId, paymentId);
        var evidence = verifier().verify(candidate).orElseThrow(this::rejected);
        applyApproval(candidate, evidence);
    }

    @Transactional(propagation = Propagation.NEVER)
    public Resolution resolve(Long merchantId, Long orderId, long paymentId) {
        Candidate candidate = candidate(merchantId, orderId, paymentId);
        var outcome = verifier().verifyOutcome(candidate);
        if (outcome instanceof Evidence evidence) {
            applyApproval(candidate, evidence);
            return Resolution.APPROVED;
        }
        if (outcome instanceof DefinitiveFailure failure) {
            if (!matches(candidate, failure.binding())) {
                throw rejected();
            }
            applyOutcome(candidate, null);
            return Resolution.DEFINITIVE_FAILURE;
        }
        return Resolution.UNRESOLVED;
    }

    private Candidate candidate(Long merchantId, Long orderId, long paymentId) {
        if (paymentId <= 0) {
            throw new IllegalArgumentException("Positive paymentId is required.");
        }
        var order = orders.getOrder(merchantId, orderId);
        if (!"PAYMENT_PENDING".equals(order.status())) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
        }
        var candidate = new Candidate(order.merchantId(), order.orderId(), paymentId,
                order.totalAmount(), order.currency());
        if (!payments.isReady(candidate.merchantId(), candidate.orderId(), paymentId, candidate.amount())) {
            throw rejected();
        }
        return candidate;
    }

    private TenantPaymentApprovalVerifier verifier() {
        var verifier = verifiers.getIfUnique();
        if (verifier == null) {
            throw rejected();
        }
        return verifier;
    }

    private void applyApproval(Candidate candidate, Evidence evidence) {
        String reference = evidence.providerTransactionId();
        if (!matches(candidate, evidence.binding()) || reference == null || reference.isBlank()
                || reference.length() > 100 || !reference.equals(reference.strip())
                || reference.chars().anyMatch(Character::isISOControl)) {
            throw rejected();
        }
        applyOutcome(candidate, reference);
    }

    private void applyOutcome(Candidate candidate, String providerTransactionId) {
        long merchantId = candidate.merchantId();
        long orderId = candidate.orderId();
        long paymentId = candidate.paymentId();
        try {
            transactions.executeWithoutResult(tx -> {
                if (providerTransactionId != null) {
                    orderTransition.markPaid(merchantId, orderId, candidate.amount(), candidate.currency());
                    payments.approveReady(merchantId, orderId, paymentId, candidate.amount(), providerTransactionId);
                    orderTransition.settlePaymentReservation(merchantId, orderId, true);
                    audit.recordPaymentApproved(merchantId, orderId);
                    outbox.append(new TenantSettlementEvent(merchantId, orderId));
                } else {
                    orderTransition.markPaymentFailed(merchantId, orderId, candidate.amount(), candidate.currency());
                    payments.failReady(merchantId, orderId, paymentId, candidate.amount());
                    orderTransition.settlePaymentReservation(merchantId, orderId, false);
                    audit.recordPaymentFailed(merchantId, orderId);
                }
            });
        } catch (DataIntegrityViolationException exception) {
            // Do not expose database details containing the provider transaction identifier.
            throw rejected();
        }
    }

    private boolean matches(Candidate expected, Candidate actual) {
        return actual != null && actual.merchantId() == expected.merchantId()
                && actual.orderId() == expected.orderId() && actual.paymentId() == expected.paymentId()
                && actual.amount() != null && expected.amount().compareTo(actual.amount()) == 0
                && expected.currency().equals(actual.currency());
    }

    private BusinessException rejected() {
        return new BusinessException(ErrorCode.PAYMENT_FAILED);
    }
}
