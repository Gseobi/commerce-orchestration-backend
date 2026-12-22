package io.github.gseobi.commerce.orchestration.inventory.api;

import java.util.List;

/** The caller authorizes merchant and order access before reading the reservation. */
public interface ReservationQuery {
    record Item(String storeId, String skuId, int quantity, String status) {}
    List<Item> find(long merchantId, long orderId);
}
