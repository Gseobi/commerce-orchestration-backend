package io.github.gseobi.commerce.orchestration.notification.service;

import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationTemplateRenderer;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class TenantSettlementNotificationTemplateRenderer implements TenantNotificationTemplateRenderer {

    private static final String SETTLEMENT_REQUESTED = "tenant.settlement-requested.v1";

    @Override
    public Optional<String> render(String templateKey, long orderId) {
        if (!SETTLEMENT_REQUESTED.equals(templateKey)) {
            return Optional.empty();
        }
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        return Optional.of("A settlement request has been recorded for order #" + orderId + ".");
    }
}
