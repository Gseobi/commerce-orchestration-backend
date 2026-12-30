package io.github.gseobi.commerce.orchestration.outbox.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.github.gseobi.commerce.orchestration.config.OutboxProperties;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxEventPublisher;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
abstract class TenantDeliveryRelay {

    private static final ObjectReader SCOPE = new ObjectMapper().readerFor(JsonNode.class)
            .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final TenantDeliveryStore deliveries;
    private final OutboxEventPublisher publisher;
    private final OutboxProperties properties;

    boolean publishNext() {
        var claimed = deliveries.claim();
        if (claimed.isEmpty()) {
            return false;
        }
        var delivery = claimed.get();
        if (!matchesScope(delivery)) {
            deliveries.quarantine(delivery);
            return true;
        }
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

    private boolean matchesScope(TenantDeliveryStore.Delivery delivery) {
        if (delivery.payload() == null) {
            return false;
        }
        try {
            JsonNode payload = SCOPE.readValue(delivery.payload());
            return payload != null && matchesId(payload.path("merchantId"), delivery.merchantId())
                    && matchesId(payload.path("orderId"), delivery.orderId());
        } catch (JsonProcessingException invalidPayload) {
            return false;
        }
    }

    private boolean matchesId(JsonNode node, long expected) {
        return expected > 0 && node.isIntegralNumber() && node.canConvertToLong() && node.longValue() == expected;
    }
}
