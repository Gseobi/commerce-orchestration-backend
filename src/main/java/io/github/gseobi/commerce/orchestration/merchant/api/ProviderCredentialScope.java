package io.github.gseobi.commerce.orchestration.merchant.api;

import java.util.Objects;
import java.util.regex.Pattern;

public record ProviderCredentialScope(
        long merchantId,
        String provider,
        ProviderCredentialEnvironment environment
) {
    private static final Pattern PROVIDER_CODE = Pattern.compile("[a-z][a-z0-9-]{0,39}");

    public ProviderCredentialScope {
        if (merchantId <= 0 || provider == null || !PROVIDER_CODE.matcher(provider).matches()) {
            throw new IllegalArgumentException("Invalid provider credential scope");
        }
        Objects.requireNonNull(environment, "Provider credential environment is required");
    }
}
