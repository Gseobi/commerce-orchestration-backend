package io.github.gseobi.commerce.orchestration.order.api;

import java.util.List;

public record CreateTenantLineOrderCommand(Long storeId, String customerId, List<Item> items) {

    public CreateTenantLineOrderCommand {
        if (items == null || items.isEmpty() || items.size() > 100) {
            throw new IllegalArgumentException("Order must contain 1 to 100 line items.");
        }
        if (items.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("Order line item is required.");
        }
        items = List.copyOf(items);
    }

    public record Item(long skuId, int quantity) {

        public Item {
            if (skuId <= 0 || quantity <= 0) {
                throw new IllegalArgumentException("SKU ID and quantity must be positive.");
            }
        }
    }

    @Override
    public String toString() {
        return "CreateTenantLineOrderCommand[redacted]";
    }
}
