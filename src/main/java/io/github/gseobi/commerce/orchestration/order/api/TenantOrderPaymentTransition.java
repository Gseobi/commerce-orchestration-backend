package io.github.gseobi.commerce.orchestration.order.api;

import java.math.BigDecimal;

/** Internal order and reservation operations in the verified payment outcome transaction. */
public interface TenantOrderPaymentTransition {

    void markPaid(long merchantId, long orderId, BigDecimal amount, String currency);

    void markPaymentFailed(long merchantId, long orderId, BigDecimal amount, String currency);

    /** Invoke after the corresponding order and payment state transitions in the same transaction. */
    void settlePaymentReservation(long merchantId, long orderId, boolean approved);
}
