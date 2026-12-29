package io.github.gseobi.commerce.orchestration.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ProductionSecretsTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ProductionSecrets.class);

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production", "local,prod", "test,production"})
    void rejectsMissingBlankAndDemoPasswordsBeforeSingletonCreation(String profiles) {
        var production = runner.withPropertyValues("spring.profiles.active=" + profiles);
        production.run(context -> assertThat(context).hasFailed());
        for (String password : new String[]{"", "commerce"}) {
            production.withPropertyValues("spring.datasource.password=" + password)
                    .run(context -> assertThat(context.getStartupFailure())
                            .hasMessage("Production requires a non-default database password"));
        }
    }

    @Test
    void checksResolvedPasswordAndPreservesLocalDefaults() {
        runner.withPropertyValues("spring.profiles.active=prod",
                "spring.datasource.password=${fixture.password:commerce}", "fixture.password=fixture-value")
                .run(context -> assertThat(context).hasNotFailed());
        runner.withPropertyValues("spring.profiles.active=local", "spring.datasource.password=commerce")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void configurationStringsDoNotIncludeCredentialsOrEndpoints() {
        String fixture = "fixture-sensitive-value";
        assertThat(new AppSecurityProperties(fixture, 60, fixture).toString()).doesNotContain(fixture);
        assertThat(new OidcProperties(fixture, fixture, fixture, null, null, null, null)
                .toString()).doesNotContain(fixture);
        assertThat(new PaymentProviderProperties(fixture, fixture, fixture, fixture, fixture, null, null, fixture)
                .toString()).doesNotContain(fixture);
    }
}
