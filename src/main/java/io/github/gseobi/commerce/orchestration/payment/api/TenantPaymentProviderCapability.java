package io.github.gseobi.commerce.orchestration.payment.api;

import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialEnvironment;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentProviderBindings.Operation;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Trusted application configuration declares supported operations for one provider and environment. */
public record TenantPaymentProviderCapability(
        String provider,
        ProviderCredentialEnvironment environment,
        Set<Operation> operations
) {
    private static final Pattern PROVIDER_CODE = Pattern.compile("[a-z][a-z0-9-]{0,39}");

    public TenantPaymentProviderCapability {
        if (provider == null || !PROVIDER_CODE.matcher(provider).matches()) {
            throw new IllegalArgumentException("Invalid payment provider code");
        }
        Objects.requireNonNull(environment, "Provider environment is required");
        operations = Set.copyOf(operations);
        if (operations.isEmpty()) {
            throw new IllegalArgumentException("A provider capability requires at least one operation");
        }
    }
}
