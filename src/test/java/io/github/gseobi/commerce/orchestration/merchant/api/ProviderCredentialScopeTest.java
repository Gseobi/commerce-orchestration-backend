package io.github.gseobi.commerce.orchestration.merchant.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.Test;

class ProviderCredentialScopeTest {

    @Test
    void acceptsCanonicalProviderCodeAndExplicitEnvironment() {
        var scope = new ProviderCredentialScope(7, "test-provider-2", ProviderCredentialEnvironment.SANDBOX);

        assertThat(scope.provider()).isEqualTo("test-provider-2");
        assertThat(scope.environment()).isEqualTo(ProviderCredentialEnvironment.SANDBOX);
    }

    @Test
    void rejectsMalformedScope() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new ProviderCredentialScope(0, "provider", ProviderCredentialEnvironment.SANDBOX));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new ProviderCredentialScope(7, "Provider", ProviderCredentialEnvironment.SANDBOX));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new ProviderCredentialScope(7, "provider/path", ProviderCredentialEnvironment.SANDBOX));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new ProviderCredentialScope(7, "a".repeat(41), ProviderCredentialEnvironment.SANDBOX));
        assertThatNullPointerException().isThrownBy(() -> new ProviderCredentialScope(7, "provider", null));
    }
}
