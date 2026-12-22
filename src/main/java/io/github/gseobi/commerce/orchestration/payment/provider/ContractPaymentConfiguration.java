package io.github.gseobi.commerce.orchestration.payment.provider;

import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialEnvironment;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings.Operation;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderCapability;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("!test & !integration-test & !local")
@ConditionalOnProperty(name = "app.payment.contracts.enabled", havingValue = "true")
@Import({ContractPaymentVerifier.class, ContractRoutes.class, ProviderHttp.class})
class ContractPaymentConfiguration {
    @Bean
    TenantPaymentProviderCapability tossPayments() {
        return capability("toss-payments");
    }

    @Bean
    TenantPaymentProviderCapability portOne() {
        return capability("portone-v2");
    }

    private TenantPaymentProviderCapability capability(String code) {
        return new TenantPaymentProviderCapability(code, ProviderCredentialEnvironment.PRODUCTION,
                Set.of(Operation.APPROVE, Operation.CONFIRM));
    }
}
