package io.github.gseobi.commerce.orchestration.order.api;

import java.math.BigDecimal;
import java.util.List;

public record TenantLineOrderView(TenantOrderView order, List<LineSnapshot> lines) {

    public TenantLineOrderView {
        lines = List.copyOf(lines);
    }

    public record LineSnapshot(
            long skuId, String skuCode, String productName, int quantity, BigDecimal unitPrice, String currency
    ) {
    }
}
