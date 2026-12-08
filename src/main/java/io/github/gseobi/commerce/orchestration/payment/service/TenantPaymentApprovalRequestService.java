package io.github.gseobi.commerce.orchestration.payment.service;

import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialScope;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalRequests;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings.Operation;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings.Resolved;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class TenantPaymentApprovalRequestService implements TenantPaymentApprovalRequests {

    private final JdbcClient jdbc;
    private final TenantPaymentProviderBindings providers;

    @Override
    @Transactional
    public Result bindForApproval(ProviderCredentialScope scope, long orderId, long paymentId) {
        Objects.requireNonNull(scope, "Provider credential scope is required");
        if (orderId <= 0 || paymentId <= 0) {
            throw new IllegalArgumentException("Positive order and payment identifiers are required");
        }

        var order = lockOrder(scope.merchantId(), orderId);
        if (order.isEmpty()) {
            return Rejected.PAYMENT_NOT_READY;
        }
        var payment = lockPayment(scope.merchantId(), orderId, paymentId);
        if (payment.isEmpty()) {
            return Rejected.PAYMENT_NOT_READY;
        }

        var existing = findBinding(scope.merchantId(), orderId, paymentId);
        var resolution = providers.resolve(scope, Operation.APPROVE);
        return switch (resolution) {
            case TenantPaymentProviderBindings.Unavailable unavailable -> new ProviderUnavailable(unavailable);
            case Resolved route -> existing.<Result>map(binding -> binding.replay(route))
                    .orElseGet(() -> createBinding(route, orderId, paymentId, order.orElseThrow(), payment.orElseThrow()));
        };
    }

    private Optional<OrderSnapshot> lockOrder(long merchantId, long orderId) {
        return jdbc.sql("""
                select status, total_amount, currency from orders
                where ownership_mode = 'TENANT' and merchant_id = :merchantId and id = :orderId
                for update
                """)
                .param("merchantId", merchantId)
                .param("orderId", orderId)
                .query((row, index) -> new OrderSnapshot(row.getString("status"),
                        row.getBigDecimal("total_amount"), row.getString("currency")))
                .optional();
    }

    private Optional<PaymentSnapshot> lockPayment(long merchantId, long orderId, long paymentId) {
        return jdbc.sql("""
                select amount, (status = 'READY' and provider_transaction_id is null) as ready
                from payments
                where ownership_mode = 'TENANT' and merchant_id = :merchantId
                    and order_id = :orderId and id = :paymentId
                for update
                """)
                .param("merchantId", merchantId)
                .param("orderId", orderId)
                .param("paymentId", paymentId)
                .query((row, index) -> new PaymentSnapshot(row.getBigDecimal("amount"), row.getBoolean("ready")))
                .optional();
    }

    private Optional<StoredBinding> findBinding(long merchantId, long orderId, long paymentId) {
        return jdbc.sql("""
                select provider_code, environment, credential_reference, request_id, amount, currency
                from tenant_payment_approval_requests
                where merchant_id = :merchantId and order_id = :orderId and payment_id = :paymentId
                """)
                .param("merchantId", merchantId)
                .param("orderId", orderId)
                .param("paymentId", paymentId)
                .query((row, index) -> new StoredBinding(orderId, paymentId, row.getString("provider_code"),
                        row.getString("environment"), row.getObject("credential_reference", UUID.class),
                        row.getObject("request_id", UUID.class), row.getBigDecimal("amount"), row.getString("currency")))
                .optional();
    }

    private Result createBinding(Resolved route, long orderId, long paymentId,
                                 OrderSnapshot order, PaymentSnapshot payment) {
        if (!"PAYMENT_PENDING".equals(order.status()) || !payment.ready()
                || order.amount().compareTo(payment.amount()) != 0) {
            return Rejected.PAYMENT_NOT_READY;
        }
        UUID requestId = UUID.randomUUID();
        var scope = route.scope();
        jdbc.sql("""
                insert into tenant_payment_approval_requests
                    (payment_id, merchant_id, order_id, request_id, provider_code, environment,
                     credential_reference, amount, currency)
                values (:paymentId, :merchantId, :orderId, :requestId, :provider, :environment,
                    :reference, :amount, :currency)
                """)
                .param("paymentId", paymentId)
                .param("merchantId", scope.merchantId())
                .param("orderId", orderId)
                .param("requestId", requestId)
                .param("provider", scope.provider())
                .param("environment", scope.environment().name())
                .param("reference", route.credentialReference())
                .param("amount", order.amount())
                .param("currency", order.currency())
                .update();
        return new Bound(scope, orderId, paymentId, requestId, route.credentialReference(),
                order.amount(), order.currency());
    }

    private record OrderSnapshot(String status, BigDecimal amount, String currency) {
    }

    private record PaymentSnapshot(BigDecimal amount, boolean ready) {
    }

    private record StoredBinding(long orderId, long paymentId, String provider, String environment, UUID reference,
                                 UUID requestId, BigDecimal amount, String currency) {

        Result replay(Resolved route) {
            var scope = route.scope();
            if (!provider.equals(scope.provider()) || !environment.equals(scope.environment().name())
                    || !reference.equals(route.credentialReference())) {
                return Rejected.ROUTE_CONFLICT;
            }
            return new Bound(scope, orderId, paymentId, requestId, reference, amount, currency);
        }
    }
}
