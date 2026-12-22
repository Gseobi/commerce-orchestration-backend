package io.github.gseobi.commerce.orchestration.orchestration.service;

import io.github.gseobi.commerce.orchestration.orchestration.financial.TenantFinancialStatus;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderQuery;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentStatusQuery;
import io.github.gseobi.commerce.orchestration.settlement.api.TenantSettlementStatusQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class TenantFinancialStatusService implements TenantFinancialStatus {
    private final TenantOrderQuery orders;
    private final TenantPaymentStatusQuery payments;
    private final TenantSettlementStatusQuery settlements;

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot get(long merchantId, long orderId) {
        var order = orders.getOrder(merchantId, orderId);
        return new Snapshot(order.orderId().toString(), order.status(),
                payments.findLatestStatus(order.merchantId(), order.orderId()).orElse(null),
                settlements.findLatestStatus(order.merchantId(), order.orderId()).orElse(null));
    }
}
