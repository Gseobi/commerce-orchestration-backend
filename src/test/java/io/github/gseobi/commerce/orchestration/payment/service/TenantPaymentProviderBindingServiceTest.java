package io.github.gseobi.commerce.orchestration.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialEnvironment;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialReferences;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialScope;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings.Operation;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings.Resolved;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings.Unavailable;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderCapability;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class TenantPaymentProviderBindingServiceTest {

    private final ProviderCredentialReferences credentials = mock(ProviderCredentialReferences.class);
    private final ProviderCredentialScope scope =
            new ProviderCredentialScope(1L, "test-provider", ProviderCredentialEnvironment.SANDBOX);
    private final TenantPaymentProviderCapability capability =
            new TenantPaymentProviderCapability(scope.provider(), scope.environment(), Set.of(Operation.CONFIRM));

    @Test
    void startsWithoutRegisteredCapabilitiesAndDoesNotQueryCredentials() {
        new ApplicationContextRunner()
                .withBean(ProviderCredentialReferences.class, () -> credentials)
                .withUserConfiguration(TenantPaymentProviderBindingService.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(TenantPaymentProviderBindings.class);
                    assertThat(context.getBean(TenantPaymentProviderBindings.class).resolve(scope, Operation.CONFIRM))
                            .isEqualTo(Unavailable.PROVIDER_NOT_REGISTERED);
                });
        verifyNoInteractions(credentials);
    }

    @Test
    void rejectsUnregisteredEnvironmentAndUnsupportedOperationBeforeLookup() {
        var service = new TenantPaymentProviderBindingService(List.of(capability), credentials);
        var production = new ProviderCredentialScope(scope.merchantId(), scope.provider(),
                ProviderCredentialEnvironment.PRODUCTION);

        assertThat(service.resolve(production, Operation.CONFIRM)).isEqualTo(Unavailable.PROVIDER_NOT_REGISTERED);
        assertThat(service.resolve(scope, Operation.APPROVE)).isEqualTo(Unavailable.OPERATION_NOT_SUPPORTED);
        verifyNoInteractions(credentials);
    }

    @Test
    void returnsOnlyActiveReferenceFromTheExactMerchantScope() {
        var service = new TenantPaymentProviderBindingService(List.of(capability), credentials);
        var otherMerchant = new ProviderCredentialScope(2L, scope.provider(), scope.environment());
        UUID reference = UUID.randomUUID();
        when(credentials.findActive(scope)).thenReturn(Optional.of(reference));
        when(credentials.findActive(otherMerchant)).thenReturn(Optional.empty());

        var resolved = service.resolve(scope, Operation.CONFIRM);
        assertThat(resolved).isEqualTo(new Resolved(scope, Operation.CONFIRM, reference));
        assertThat(resolved.toString()).doesNotContain(reference.toString());
        assertThat(service.resolve(otherMerchant, Operation.CONFIRM))
                .isEqualTo(Unavailable.ACTIVE_BINDING_NOT_FOUND);
        verify(credentials).findActive(scope);
        verify(credentials).findActive(otherMerchant);
        verifyNoMoreInteractions(credentials);
    }

    @Test
    void rejectsDuplicateDescriptorsForTheSameProviderAndEnvironment() {
        var duplicate = new TenantPaymentProviderCapability(scope.provider(), scope.environment(),
                Set.of(Operation.APPROVE));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new TenantPaymentProviderBindingService(List.of(capability, duplicate), credentials));
        verifyNoInteractions(credentials);
    }
}
