package io.github.gseobi.commerce.orchestration.payment.service;

import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialEnvironment;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialReferences;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialScope;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderCapability;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;

@Service
class TenantPaymentProviderBindingService implements TenantPaymentProviderBindings {

    private final Map<ProviderKey, TenantPaymentProviderCapability> catalog;
    private final ProviderCredentialReferences credentials;

    TenantPaymentProviderBindingService(List<TenantPaymentProviderCapability> capabilities,
            ProviderCredentialReferences credentials) {
        Map<ProviderKey, TenantPaymentProviderCapability> entries = new HashMap<>();
        for (var capability : capabilities) {
            var key = new ProviderKey(capability.provider(), capability.environment());
            if (entries.putIfAbsent(key, capability) != null) {
                throw new IllegalArgumentException("Duplicate payment provider capability for an environment");
            }
        }
        this.catalog = Map.copyOf(entries);
        this.credentials = credentials;
    }

    @Override
    public Resolution resolve(ProviderCredentialScope scope, Operation operation) {
        Objects.requireNonNull(scope, "Provider credential scope is required");
        Objects.requireNonNull(operation, "Payment operation is required");

        var capability = catalog.get(new ProviderKey(scope.provider(), scope.environment()));
        if (capability == null) {
            return Unavailable.PROVIDER_NOT_REGISTERED;
        }
        if (!capability.operations().contains(operation)) {
            return Unavailable.OPERATION_NOT_SUPPORTED;
        }
        return credentials.findActive(scope)
                .<Resolution>map(reference -> new Resolved(scope, operation, reference))
                .orElse(Unavailable.ACTIVE_BINDING_NOT_FOUND);
    }

    private record ProviderKey(String provider, ProviderCredentialEnvironment environment) {
    }
}
