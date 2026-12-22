package io.github.gseobi.commerce.orchestration.payment.provider;

import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialEnvironment;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialScope;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

@RequiredArgsConstructor
class ContractRoutes {
    private final JdbcTemplate jdbc;
    private final TenantPaymentProviderBindings bindings;
    private final TransactionOperations transactions;

    record Route(ProviderCredentialScope scope, UUID reference, UUID request, BigDecimal amount) {
        String setting(String field) {
            String code = scope.provider().replace('-', '_').toUpperCase(Locale.ROOT);
            String key = reference.toString().replace("-", "").toUpperCase(Locale.ROOT);
            return System.getenv("COMMERCE_PG_" + scope.merchantId() + "_" + code + "_" + key + "_" + field);
        }

        @Override public String toString() { return "Route[redacted]"; }
    }

    Optional<Route> ready(long merchant, long order, long payment) {
        return jdbc.query("""
                select r.provider_code, r.credential_reference, r.request_id, r.amount
                from tenant_payment_approval_requests r
                join payments p on p.merchant_id = r.merchant_id and p.order_id = r.order_id and p.id = r.payment_id
                join orders o on o.merchant_id = r.merchant_id and o.id = r.order_id
                where r.merchant_id = ? and r.order_id = ? and r.payment_id = ?
                  and r.environment = 'PRODUCTION' and r.currency = 'KRW'
                  and o.status = 'PAYMENT_PENDING' and p.status = 'READY' and p.provider_transaction_id is null
                  and r.amount = p.amount and r.amount = o.total_amount and o.currency = r.currency
                  and r.amount > 0 and r.amount = trunc(r.amount)
                """, (rs, row) -> new Route(new ProviderCredentialScope(merchant, rs.getString(1),
                        ProviderCredentialEnvironment.PRODUCTION), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getBigDecimal(4)), merchant, order, payment)
                .stream().findFirst().filter(this::active);
    }

    boolean active(Route route) {
        return bindings.resolve(route.scope(), TenantPaymentProviderBindings.Operation.CONFIRM)
                instanceof TenantPaymentProviderBindings.Resolved match
                && match.credentialReference().equals(route.reference());
    }

    boolean claim(Route route) {
        return Boolean.TRUE.equals(transactions.execute(tx -> jdbc.update("""
                insert into tenant_toss_confirmation_claims(request_id)
                select r.request_id from tenant_payment_approval_requests r
                join payments p on p.id = r.payment_id and p.merchant_id = r.merchant_id
                join orders o on o.id = r.order_id and o.merchant_id = r.merchant_id
                join merchant_provider_credential_references c
                  on c.reference = r.credential_reference and c.merchant_id = r.merchant_id
                  and c.provider_code = r.provider_code and c.environment = r.environment
                join merchants m on m.id = r.merchant_id
                where r.request_id = ? and r.provider_code = 'toss-payments' and r.environment = 'PRODUCTION'
                  and c.status = 'ACTIVE' and m.status = 'ACTIVE' and o.status = 'PAYMENT_PENDING'
                  and p.status = 'READY' and p.provider_transaction_id is null
                  and o.total_amount = r.amount and p.amount = r.amount and o.currency = r.currency
                on conflict do nothing
                """, route.request()) == 1));
    }
}
