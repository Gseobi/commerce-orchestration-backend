package io.github.gseobi.commerce.orchestration.integration;

import static io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialEnvironment.PRODUCTION;
import static io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialEnvironment.SANDBOX;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialReferences;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialScope;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantRepository;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
class ProviderCredentialReferenceIntegrationTest extends TestcontainersIntegrationSupport {

    @Autowired
    private ProviderCredentialReferences references;

    @Autowired
    private MerchantApplication merchants;

    @Autowired
    private MerchantRepository merchantRepository;

    @Test
    void resolvesOnlyTheActiveReferenceForTheExactMerchantProviderAndEnvironment() {
        long first = registerMerchant("FIRST");
        long second = registerMerchant("SECOND");
        var sandbox = new ProviderCredentialScope(first, "test-provider", SANDBOX);
        var production = new ProviderCredentialScope(first, "test-provider", PRODUCTION);
        var otherProvider = new ProviderCredentialScope(first, "other-provider", SANDBOX);
        var otherMerchant = new ProviderCredentialScope(second, "test-provider", SANDBOX);

        UUID sandboxReference = references.registerPending(sandbox).orElseThrow();
        UUID productionReference = references.registerPending(production).orElseThrow();
        UUID otherProviderReference = references.registerPending(otherProvider).orElseThrow();
        UUID otherMerchantReference = references.registerPending(otherMerchant).orElseThrow();

        assertThat(references.findActive(sandbox)).isEmpty();
        assertThat(references.activate(production, sandboxReference)).isFalse();
        assertThat(references.activate(otherProvider, sandboxReference)).isFalse();
        assertThat(references.activate(otherMerchant, sandboxReference)).isFalse();
        assertThat(references.activate(sandbox, sandboxReference)).isTrue();
        assertThat(references.activate(production, productionReference)).isTrue();
        assertThat(references.activate(otherProvider, otherProviderReference)).isTrue();
        assertThat(references.activate(otherMerchant, otherMerchantReference)).isTrue();

        assertThat(references.findActive(sandbox)).contains(sandboxReference);
        assertThat(references.findActive(production)).contains(productionReference);
        assertThat(references.findActive(otherProvider)).contains(otherProviderReference);
        assertThat(references.findActive(otherMerchant)).contains(otherMerchantReference);
        assertThat(references.disable(otherMerchant, sandboxReference)).isFalse();
        assertThat(references.findActive(sandbox)).contains(sandboxReference);
    }

    @Test
    void returnsSamePendingReferenceUnderConcurrencyAndDoesNotReactivateDisabledReference() throws Exception {
        var scope = new ProviderCredentialScope(registerMerchant("FIRST"), "test-provider", SANDBOX);
        var start = new CompletableFuture<Void>();
        var first = start.thenApplyAsync(ignored -> references.registerPending(scope));
        var second = start.thenApplyAsync(ignored -> references.registerPending(scope));
        start.complete(null);

        var firstResult = first.get(10, TimeUnit.SECONDS);
        var secondResult = second.get(10, TimeUnit.SECONDS);
        UUID reference = firstResult.orElseThrow();
        assertThat(secondResult).contains(reference);
        assertThat(references.registerPending(scope)).contains(reference);

        assertThat(references.activate(scope, reference)).isTrue();
        assertThat(references.registerPending(scope)).isEmpty();
        assertThat(references.activate(scope, reference)).isFalse();
        assertThat(references.disable(scope, reference)).isTrue();
        assertThat(references.disable(scope, reference)).isFalse();
        assertThat(references.findActive(scope)).isEmpty();
        assertThat(references.activate(scope, reference)).isFalse();
        assertThat(references.registerPending(scope)).isEmpty();
    }

    @Test
    void suspendedOrUnknownMerchantCannotReserveActivateOrResolve() {
        long id = registerMerchant("FIRST");
        var active = new ProviderCredentialScope(id, "test-provider", SANDBOX);
        var pending = new ProviderCredentialScope(id, "test-provider", PRODUCTION);
        var unbound = new ProviderCredentialScope(id, "other-provider", SANDBOX);
        var unknown = new ProviderCredentialScope(Long.MAX_VALUE, "test-provider", SANDBOX);
        UUID activeReference = references.registerPending(active).orElseThrow();
        UUID pendingReference = references.registerPending(pending).orElseThrow();
        assertThat(references.activate(active, activeReference)).isTrue();

        var merchant = merchantRepository.findById(id).orElseThrow();
        merchant.suspend();
        merchantRepository.saveAndFlush(merchant);

        assertThat(references.findActive(active)).isEmpty();
        assertThat(references.registerPending(unbound)).isEmpty();
        assertThat(references.activate(pending, pendingReference)).isFalse();
        assertThat(references.findActive(unknown)).isEmpty();
        assertThat(references.registerPending(unknown)).isEmpty();
        assertThat(references.activate(unknown, activeReference)).isFalse();
        assertThat(references.disable(active, activeReference)).isTrue();
    }

    private long registerMerchant(String code) {
        return merchants.registerMerchant(new MerchantRegistrationCommand(code, code, "Asia/Seoul")).id();
    }
}
