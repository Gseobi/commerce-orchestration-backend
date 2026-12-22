package io.github.gseobi.commerce.orchestration.orchestration.dashboard;

import java.util.Map;

public interface MerchantDashboard {
    record Snapshot(String merchantId, String asOf, Map<String, Long> orders,
                    Map<String, Long> payments, Map<String, Long> settlements,
                    String reservedUnits, long shortageCount) {}

    Snapshot read(long merchantId);
}
