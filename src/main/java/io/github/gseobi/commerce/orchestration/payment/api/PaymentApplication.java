package io.github.gseobi.commerce.orchestration.payment.api;

import java.math.BigDecimal;
import java.util.List;

public interface PaymentApplication {

    /** Apply once inside the order's result transaction. No provider I/O in this step. */
    @FunctionalInterface
    interface Completion {
        PaymentResponse apply();
    }

    Completion requestApproval(String paymentRequestId, Long orderId, BigDecimal amount, String description);

    Completion requestCancellation(Long orderId, String reason);

    List<String> getPaymentStatuses(Long orderId);
}
