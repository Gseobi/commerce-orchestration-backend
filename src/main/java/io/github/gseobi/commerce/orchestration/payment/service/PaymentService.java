package io.github.gseobi.commerce.orchestration.payment.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.payment.api.PaymentApplication;
import io.github.gseobi.commerce.orchestration.payment.api.PaymentResponse;
import io.github.gseobi.commerce.orchestration.payment.client.PaymentProviderClient;
import io.github.gseobi.commerce.orchestration.payment.client.PaymentProviderResult;
import io.github.gseobi.commerce.orchestration.payment.entity.Payment;
import io.github.gseobi.commerce.orchestration.payment.entity.PaymentStatus;
import io.github.gseobi.commerce.orchestration.payment.repository.PaymentRepository;
import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class PaymentService implements PaymentApplication {

    private final PaymentProviderClient paymentProviderClient;
    private final PaymentRepository paymentRepository;

    @Transactional(propagation = Propagation.NEVER)
    @Override
    public Completion requestApproval(String paymentRequestId, Long orderId, BigDecimal amount, String description) {
        Payment existingPayment = paymentRepository.findByPaymentRequestId(paymentRequestId).orElse(null);
        if (existingPayment != null) {
            if (!orderId.equals(existingPayment.getOrderId()) || amount.compareTo(existingPayment.getAmount()) != 0) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "Payment request mismatch");
            }
            return () -> toResponse(existingPayment);
        }

        PaymentProviderResult result;
        try {
            result = paymentProviderClient.approve(orderId, amount, description);
        } catch (RuntimeException unavailable) {
            result = null;
        }
        PaymentProviderResult decision = result != null && result.status() != null ? result :
                new PaymentProviderResult(PaymentStatus.CONFIRMATION_REQUIRED, null, "Verify payment with provider");
        return () -> recordApproval(paymentRequestId, orderId, amount, decision);
    }

    private PaymentResponse recordApproval(String paymentRequestId, Long orderId, BigDecimal amount,
                                           PaymentProviderResult providerResult) {
        Payment payment = Payment.requested(
                paymentRequestId,
                orderId,
                providerResult.status(),
                amount,
                providerResult.providerReference()
        );
        Payment savedPayment = paymentRepository.save(payment);
        if (providerResult.status() != PaymentStatus.APPROVED) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, providerResult.message());
        }
        return toResponse(savedPayment);
    }

    private PaymentResponse toResponse(Payment payment) {
        return PaymentResponse.of(
                payment.getId(),
                payment.getOrderId(),
                payment.getStatus().name(),
                payment.getAmount(),
                payment.getProviderReference()
        );
    }

    @Transactional(propagation = Propagation.NEVER)
    @Override
    public Completion requestCancellation(Long orderId, String reason) {
        Payment latestPayment = paymentRepository.findTopByOrderIdOrderByIdDesc(orderId);
        if (latestPayment == null) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "취소할 결제 이력이 없습니다.");
        }
        if (latestPayment.getStatus() == PaymentStatus.CANCELLED) {
            return () -> toResponse(latestPayment);
        }
        if (latestPayment.getStatus() != PaymentStatus.APPROVED) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "승인이 확인된 결제만 취소할 수 있습니다.");
        }
        PaymentProviderResult providerResult;
        try {
            providerResult = paymentProviderClient.cancel(orderId, reason);
        } catch (RuntimeException failure) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "결제 취소 결과 확인이 필요합니다.");
        }
        if (providerResult == null || providerResult.status() != PaymentStatus.CANCELLED) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "결제 취소가 확인되지 않았습니다.");
        }
        return () -> {
            latestPayment.changeStatus(PaymentStatus.CANCELLED);
            latestPayment.changeProviderReference(providerResult.providerReference());
            paymentRepository.save(latestPayment);
            return toResponse(latestPayment);
        };
    }

    @Override
    public List<String> getPaymentStatuses(Long orderId) {
        return paymentRepository.findAllByOrderIdOrderByIdAsc(orderId)
                .stream()
                .map(payment -> payment.getStatus().name())
                .toList();
    }
}
