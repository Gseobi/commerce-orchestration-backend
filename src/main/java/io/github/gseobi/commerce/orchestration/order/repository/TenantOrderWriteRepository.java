package io.github.gseobi.commerce.orchestration.order.repository;

import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantLineOrderView.LineSnapshot;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class TenantOrderWriteRepository {

    private final JdbcClient jdbc;

    public long insert(long merchantId, CreateTenantOrderCommand command, String timezone, String recoveryPolicy) {
        return insertIfAbsent(merchantId, null, command, timezone, recoveryPolicy).orElseThrow();
    }

    public Optional<Long> insertIfAbsent(long merchantId, UUID requestId, CreateTenantOrderCommand command,
            String timezone, String recoveryPolicy) {
        return jdbc.sql("""
                insert into orders (ownership_mode, merchant_id, store_id, store_timezone,
                    store_recovery_policy, customer_id, total_amount, currency, status, created_at, updated_at,
                    creation_request_id)
                values ('TENANT', :merchantId, :storeId, :timezone, :recoveryPolicy, :customerId, :amount,
                    :currency, 'CREATED', statement_timestamp(), statement_timestamp(), :requestId)
                on conflict (merchant_id, creation_request_id)
                    where ownership_mode = 'TENANT' and creation_request_id is not null
                    do nothing
                returning id
                """)
                .param("merchantId", merchantId)
                .param("storeId", command.storeId())
                .param("timezone", timezone)
                .param("recoveryPolicy", recoveryPolicy)
                .param("customerId", command.customerId())
                .param("amount", command.totalAmount())
                .param("currency", command.currency())
                .param("requestId", requestId, Types.OTHER)
                .query(Long.class)
                .optional();
    }

    public Optional<CreationMatch> findCreationRequest(long merchantId, UUID requestId,
            CreateTenantOrderCommand command) {
        return jdbc.sql("""
                select o.id, (o.store_id = :storeId and o.customer_id = :customerId
                    and o.total_amount = :amount and o.currency = :currency
                    and not exists (
                        select 1 from tenant_order_lines line
                        where line.merchant_id = o.merchant_id and line.order_id = o.id
                    )) as same_input
                from orders o
                where o.ownership_mode = 'TENANT' and o.merchant_id = :merchantId and o.creation_request_id = :requestId
                """)
                .param("merchantId", merchantId)
                .param("requestId", requestId)
                .param("storeId", command.storeId())
                .param("customerId", command.customerId())
                .param("amount", command.totalAmount())
                .param("currency", command.currency())
                .query((row, index) -> new CreationMatch(row.getLong("id"), row.getBoolean("same_input")))
                .optional();
    }

    public Optional<CreationMatch> findLineCreationRequest(long merchantId, UUID requestId, long storeId,
            String customerId) {
        return jdbc.sql("""
                select id, (store_id = :storeId and customer_id = :customerId) as same_input
                from orders
                where ownership_mode = 'TENANT' and merchant_id = :merchantId and creation_request_id = :requestId
                """)
                .param("merchantId", merchantId)
                .param("requestId", requestId)
                .param("storeId", storeId)
                .param("customerId", customerId)
                .query((row, index) -> new CreationMatch(row.getLong("id"), row.getBoolean("same_input")))
                .optional();
    }

    public void insertLine(long merchantId, long orderId, LineSnapshot line) {
        jdbc.sql("""
                insert into tenant_order_lines (merchant_id, order_id, sku_id, sku_code, product_name,
                    quantity, unit_price, currency)
                values (:merchantId, :orderId, :skuId, :skuCode, :productName, :quantity, :unitPrice, :currency)
                """)
                .param("merchantId", merchantId)
                .param("orderId", orderId)
                .param("skuId", line.skuId())
                .param("skuCode", line.skuCode())
                .param("productName", line.productName())
                .param("quantity", line.quantity())
                .param("unitPrice", line.unitPrice())
                .param("currency", line.currency())
                .update();
    }

    public List<LineSnapshot> findLines(long merchantId, long orderId) {
        return jdbc.sql("""
                select sku_id, sku_code, product_name, quantity, unit_price, currency
                from tenant_order_lines
                where merchant_id = :merchantId and order_id = :orderId
                order by sku_id
                """)
                .param("merchantId", merchantId)
                .param("orderId", orderId)
                .query((row, index) -> new LineSnapshot(row.getLong("sku_id"), row.getString("sku_code"),
                        row.getString("product_name"), row.getInt("quantity"),
                        row.getBigDecimal("unit_price"), row.getString("currency")))
                .list();
    }

    public record CreationMatch(long orderId, boolean sameInput) {
    }

    public int cancelCreated(long merchantId, long orderId) {
        return jdbc.sql("""
                update orders set status = 'CANCELLED', updated_at = statement_timestamp()
                where ownership_mode = 'TENANT' and merchant_id = :merchantId and id = :orderId
                    and store_id is not null and status = 'CREATED'
                """)
                .param("merchantId", merchantId)
                .param("orderId", orderId)
                .update();
    }

    public int claimPayment(long merchantId, long orderId) {
        return jdbc.sql("""
                update orders set status = 'PAYMENT_PENDING', updated_at = statement_timestamp()
                where ownership_mode = 'TENANT' and merchant_id = :merchantId and id = :orderId
                    and store_id is not null and status = 'CREATED'
                    and not exists (
                        select 1 from tenant_order_lines line
                        where line.merchant_id = orders.merchant_id and line.order_id = orders.id
                    )
                """)
                .param("merchantId", merchantId)
                .param("orderId", orderId)
                .update();
    }

    public int markPaid(long merchantId, long orderId, BigDecimal amount, String currency) {
        return jdbc.sql("""
                update orders set status = 'PAID', updated_at = statement_timestamp()
                where ownership_mode = 'TENANT' and merchant_id = :merchantId and id = :orderId
                    and store_id is not null and status = 'PAYMENT_PENDING'
                    and total_amount = :amount and currency = :currency
                    and not exists (
                        select 1 from tenant_order_lines line
                        where line.merchant_id = orders.merchant_id and line.order_id = orders.id
                    )
                """)
                .param("merchantId", merchantId)
                .param("orderId", orderId)
                .param("amount", amount)
                .param("currency", currency)
                .update();
    }
}
