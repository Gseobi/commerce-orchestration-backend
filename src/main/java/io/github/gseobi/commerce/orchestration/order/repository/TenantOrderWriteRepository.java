package io.github.gseobi.commerce.orchestration.order.repository;

import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import java.math.BigDecimal;
import java.sql.Types;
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
                select id, (store_id = :storeId and customer_id = :customerId
                    and total_amount = :amount and currency = :currency) as same_input
                from orders
                where ownership_mode = 'TENANT' and merchant_id = :merchantId and creation_request_id = :requestId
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
                """)
                .param("merchantId", merchantId)
                .param("orderId", orderId)
                .param("amount", amount)
                .param("currency", currency)
                .update();
    }
}
