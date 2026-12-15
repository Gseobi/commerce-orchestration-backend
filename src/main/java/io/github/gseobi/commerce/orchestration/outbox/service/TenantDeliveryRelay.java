package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.config.OutboxProperties;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxEventPublisher;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
abstract class TenantDeliveryRelay {

    private final TenantDeliveryStore deliveries;
    private final OutboxEventPublisher publisher;
    private final OutboxProperties properties;

    boolean publishNext() {
        var claimed = deliveries.claim();
        if (claimed.isEmpty()) {
            return false;
        }
        var delivery = claimed.get();
        var result = publisher.publish(new OutboxPublishMessage(delivery.orderId(),
                deliveries.topic(), deliveries.eventType(), delivery.payload()));
        int attempts = delivery.retryCount() + 1;
        long delay = Math.min(properties.maxBackoff().toMillis(), Math.round(properties.initialBackoff().toMillis()
                * Math.pow(properties.backoffMultiplier(), attempts - 1)));
        if (!deliveries.finish(delivery, result, attempts >= properties.maxRetryCount(), delay)) {
            log.info("event=tenant_delivery_lease_lost type={} outboxId={}", deliveries.eventType(), delivery.id());
        }
        return true;
    }
}
