package io.github.gseobi.commerce.orchestration.orchestration.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.InventoryOverview;
import io.github.gseobi.commerce.orchestration.orchestration.dashboard.MerchantDashboard;
import io.github.gseobi.commerce.orchestration.order.api.OrderStatusCounts;
import io.github.gseobi.commerce.orchestration.payment.api.PaymentStatusCounts;
import io.github.gseobi.commerce.orchestration.settlement.api.SettlementStatusCounts;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class MerchantDashboardService implements MerchantDashboard {
    private final OrderStatusCounts orders;
    private final PaymentStatusCounts payments;
    private final SettlementStatusCounts settlements;
    private final InventoryOverview inventory;
    private final DashboardTrendQuery trends;

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot read(long merchantId, int days) {
        if (days != 7 && days != 30 && days != 90) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        var window = trends.window();
        var counts = orders.count(merchantId);
        long total = sum(counts);
        var stock = inventory.current(merchantId);
        return new Snapshot(Long.toString(merchantId), window.asOf(), counts,
                includeMissing(total, payments.count(merchantId)),
                includeMissing(total, settlements.count(merchantId)),
                stock.reservedUnits(), stock.shortageCount(), days, window.through().toString(),
                trends.daily(merchantId, window.through(), days));
    }

    private static Map<String, Long> includeMissing(long total, Map<String, Long> counts) {
        long missing = total - sum(counts);
        if (missing < 0 || counts.containsKey("NO_RECORD")) {
            throw new IllegalStateException("Inconsistent merchant dashboard counts");
        }
        if (missing == 0) return counts;
        var complete = new HashMap<>(counts);
        complete.put("NO_RECORD", missing);
        return Map.copyOf(complete);
    }

    private static long sum(Map<String, Long> counts) {
        return counts.values().stream().mapToLong(Long::longValue).sum();
    }
}
