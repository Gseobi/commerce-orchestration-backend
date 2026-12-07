package io.github.gseobi.commerce.orchestration.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class TenantSettlementNotificationTemplateRendererTest {

    private static final String SETTLEMENT_REQUESTED = "tenant.settlement-requested.v1";

    private final TenantSettlementNotificationTemplateRenderer renderer =
            new TenantSettlementNotificationTemplateRenderer();

    @Test
    void rendersPlainTextForTheKnownKeyUsingOnlyTheOrderId() {
        assertThat(renderer.render(SETTLEMENT_REQUESTED, 42))
                .contains("A settlement request has been recorded for order #42.");
    }

    @Test
    void doesNotSubstituteAnotherVersionOrRenderArbitraryTemplateText() {
        assertThat(renderer.render("tenant.settlement-requested.v2", 42)).isEmpty();
        assertThat(renderer.render("<script>untrusted template key</script>", 42)).isEmpty();
        assertThat(renderer.render(null, 42)).isEmpty();
    }

    @Test
    void keepsEachDeliveryContextIndependent() {
        var first = renderer.render(SETTLEMENT_REQUESTED, 101);
        var second = renderer.render(SETTLEMENT_REQUESTED, 202);

        assertThat(first).contains("A settlement request has been recorded for order #101.");
        assertThat(second).contains("A settlement request has been recorded for order #202.");
        assertThat(renderer.render(SETTLEMENT_REQUESTED, 101)).isEqualTo(first);
    }

    @Test
    void rejectsNonPositiveOrderIdsForTheKnownTemplate() {
        assertThatIllegalArgumentException().isThrownBy(() -> renderer.render(SETTLEMENT_REQUESTED, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> renderer.render(SETTLEMENT_REQUESTED, -1));
    }
}
