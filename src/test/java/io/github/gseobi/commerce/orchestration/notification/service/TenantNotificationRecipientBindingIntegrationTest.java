package io.github.gseobi.commerce.orchestration.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationRecipientBindings;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationTransport;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest
class TenantNotificationRecipientBindingIntegrationTest extends TestcontainersIntegrationSupport {

    @Autowired private MerchantApplication merchants;
    @Autowired private TenantNotificationRecipientBindings bindings;
    @Autowired private ApplicationContext context;

    @Test
    void lookupAndRevocationStayInsideTheMerchantScope() {
        long first = merchant("recipient-first");
        long second = merchant("recipient-second");
        UUID reference = UUID.randomUUID();

        assertThat(bindings.findActiveReference(first)).isEmpty();
        assertThat(bindings.bind(first, reference)).isTrue();
        assertThat(bindings.findActiveReference(first)).contains(reference);
        assertThat(bindings.findActiveReference(second)).isEmpty();
        assertThat(bindings.isActive(second, reference)).isFalse();
        assertThat(bindings.revoke(second, reference)).isFalse();

        assertThat(bindings.bind(second, reference)).isTrue();
        assertThat(bindings.revoke(first, reference)).isTrue();
        assertThat(bindings.isActive(first, reference)).isFalse();
        assertThat(bindings.isActive(second, reference)).isTrue();
        assertThat(context.getBeansOfType(TenantNotificationTransport.class)).isEmpty();
    }

    @Test
    void aRevokedReferenceCannotBeRestoredOrResolveToItsReplacement() {
        long merchant = merchant("recipient-rotation");
        UUID original = UUID.randomUUID();
        UUID replacement = UUID.randomUUID();

        assertThat(bindings.bind(merchant, original)).isTrue();
        assertThat(bindings.bind(merchant, original)).isFalse();
        assertThat(bindings.bind(merchant, replacement)).isFalse();
        assertThat(bindings.revoke(merchant, original)).isTrue();
        assertThat(bindings.revoke(merchant, original)).isFalse();
        assertThat(bindings.findActiveReference(merchant)).isEmpty();
        assertThat(bindings.bind(merchant, original)).isFalse();
        assertThat(bindings.bind(merchant, replacement)).isTrue();
        assertThat(bindings.findActiveReference(merchant)).contains(replacement);
        assertThat(bindings.isActive(merchant, original)).isFalse();
    }

    @Test
    void concurrentBindsLeaveOneActiveReference() throws Exception {
        long merchant = merchant("recipient-race");
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var start = new CompletableFuture<Void>();
        var firstResult = start.thenApplyAsync(ignored -> bindings.bind(merchant, first));
        var secondResult = start.thenApplyAsync(ignored -> bindings.bind(merchant, second));

        start.complete(null);
        boolean firstBound = firstResult.get(10, TimeUnit.SECONDS);
        boolean secondBound = secondResult.get(10, TimeUnit.SECONDS);

        assertThat(firstBound).isNotEqualTo(secondBound);
        assertThat(bindings.findActiveReference(merchant)).contains(firstBound ? first : second);
    }

    private long merchant(String code) {
        return merchants.registerMerchant(new MerchantRegistrationCommand(code, "Recipient fixture", "UTC")).id();
    }
}
