package io.github.gseobi.commerce.orchestration.notification.api;

import java.util.Optional;

public interface TenantNotificationTemplateRenderer {

    /**
     * Renders plain text from a versioned template key and the order ID from a scoped delivery.
     * An unsupported key produces no message.
     */
    Optional<String> render(String templateKey, long orderId);
}
