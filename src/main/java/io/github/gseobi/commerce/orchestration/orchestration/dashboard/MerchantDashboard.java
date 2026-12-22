package io.github.gseobi.commerce.orchestration.orchestration.dashboard;

import java.util.List;
import java.util.Map;

public interface MerchantDashboard {
    record Day(String date, String currency, long orderCount, long approvedCount, String approvedAmount) {}

    record Snapshot(String merchantId, String asOf, Map<String, Long> orders,
                    Map<String, Long> payments, Map<String, Long> settlements,
                    String reservedUnits, long shortageCount, int days, String through, List<Day> daily) {}

    Snapshot read(long merchantId, int days);
}
