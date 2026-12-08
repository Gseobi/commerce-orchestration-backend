package io.github.gseobi.commerce.orchestration.orchestration.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialEnvironment;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialReferences;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialScope;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalRequests;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalRequests.Bound;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalRequests.ProviderUnavailable;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalRequests.Rejected;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings.Operation;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings.Unavailable;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderCapability;
import java.math.BigDecimal;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest
@Import(TenantPaymentApprovalRequestIntegrationTest.Capabilities.class)
class TenantPaymentApprovalRequestIntegrationTest extends TestcontainersIntegrationSupport {

    @Autowired private TenantPaymentPreparation preparation;
    @Autowired private TenantPaymentApprovalRequests requests;
    @Autowired private TenantOrderCommands orders;
    @Autowired private MerchantApplication merchants;
    @Autowired private ProviderCredentialReferences credentials;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void concurrentBindingReusesIdentityAndPreservesPaymentState() throws Exception {
        var fixture = preparedPayment("A");
        var reference = credentials.registerPending(fixture.scope()).orElseThrow();
        assertThat(credentials.activate(fixture.scope(), reference)).isTrue();

        var start = new CyclicBarrier(2);
        Bound first;
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = workers.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return bind(fixture);
            });
            var b = workers.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return bind(fixture);
            });
            first = (Bound) a.get(15, TimeUnit.SECONDS);
            assertThat(b.get(15, TimeUnit.SECONDS)).isEqualTo(first);
        }
        assertThat(first.credentialReference()).isEqualTo(reference);
        assertThat(first.amount()).isEqualByComparingTo("10.25");
        assertThat(first.currency()).isEqualTo("KRW");
        assertThat(jdbc.queryForObject("select count(*) from tenant_payment_approval_requests", Long.class)).isOne();
        assertThat(jdbc.queryForObject("select status from payments where id = ?", String.class, fixture.paymentId()))
                .isEqualTo("READY");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isZero();
        assertThatThrownBy(() -> jdbc.update("""
                update tenant_payment_approval_requests set amount = 1 where payment_id = ?
                """, fixture.paymentId())).isInstanceOf(DataIntegrityViolationException.class);

        jdbc.update("update orders set status = 'PAID' where id = ?", fixture.orderId());
        jdbc.update("update payments set status = 'APPROVED' where id = ?", fixture.paymentId());
        assertThat(bind(fixture)).isEqualTo(first);

        var alternate = new ProviderCredentialScope(fixture.scope().merchantId(),
                fixture.scope().provider(), ProviderCredentialEnvironment.PRODUCTION);
        credentials.activate(alternate, credentials.registerPending(alternate).orElseThrow());
        assertThat(requests.bindForApproval(alternate, fixture.orderId(), fixture.paymentId()))
                .isEqualTo(Rejected.ROUTE_CONFLICT);

        assertThat(credentials.disable(fixture.scope(), reference)).isTrue();
        assertThat(bind(fixture)).isEqualTo(new ProviderUnavailable(Unavailable.ACTIVE_BINDING_NOT_FOUND));
        assertThat(jdbc.queryForObject("select count(*) from tenant_payment_approval_requests", Long.class)).isOne();
    }

    @Test
    void rejectsForeignAndMismatchedRecordsOrUnavailableBinding() {
        var fixture = preparedPayment("A");
        var foreign = preparedPayment("B");
        assertThat(requests.bindForApproval(foreign.scope(), fixture.orderId(), fixture.paymentId()))
                .isEqualTo(Rejected.PAYMENT_NOT_READY);
        assertThat(requests.bindForApproval(fixture.scope(), fixture.orderId(), foreign.paymentId()))
                .isEqualTo(Rejected.PAYMENT_NOT_READY);
        assertThat(bind(fixture)).isEqualTo(new ProviderUnavailable(Unavailable.ACTIVE_BINDING_NOT_FOUND));
        credentials.activate(fixture.scope(), credentials.registerPending(fixture.scope()).orElseThrow());
        jdbc.update("update payments set amount = ? where id = ?", new BigDecimal("3.00"), fixture.paymentId());
        assertThat(bind(fixture)).isEqualTo(Rejected.PAYMENT_NOT_READY);
        assertThat(jdbc.queryForObject("select count(*) from tenant_payment_approval_requests", Long.class)).isZero();
    }

    private TenantPaymentApprovalRequests.Result bind(Prepared fixture) {
        return requests.bindForApproval(fixture.scope(), fixture.orderId(), fixture.paymentId());
    }

    private Prepared preparedPayment(String code) {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand(code, code, "UTC")).id();
        long store = merchants.registerStore(new StoreRegistrationCommand(merchant, code, code)).id();
        long order = orders.create(merchant, new CreateTenantOrderCommand(
                store, "fixture", new BigDecimal("10.25"), "KRW")).orderId();
        return new Prepared(new ProviderCredentialScope(merchant, "fixture-provider",
                ProviderCredentialEnvironment.SANDBOX), order, preparation.prepare(merchant, order));
    }

    private record Prepared(ProviderCredentialScope scope, long orderId, long paymentId) {
    }

    @TestConfiguration
    static class Capabilities {

        @Bean
        TenantPaymentProviderCapability sandboxFixture() {
            return new TenantPaymentProviderCapability("fixture-provider", ProviderCredentialEnvironment.SANDBOX,
                    Set.of(Operation.APPROVE));
        }

        @Bean
        TenantPaymentProviderCapability productionFixture() {
            return new TenantPaymentProviderCapability("fixture-provider", ProviderCredentialEnvironment.PRODUCTION,
                    Set.of(Operation.APPROVE));
        }
    }
}
