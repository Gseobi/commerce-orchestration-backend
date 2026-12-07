package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.config.OutboxProperties;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxEventPublisher;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishMessage;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class TenantSettlementRelay {

    private final TenantSettlementDeliveryStore deliveries;
    private final OutboxEventPublisher publisher;
    private final OutboxProperties properties;

    boolean publishNext() {
        var claimed = deliveries.claim();
        if (claimed.isEmpty()) {
            return false;
        }
        var delivery = claimed.get();
        var result = publisher.publish(new OutboxPublishMessage(delivery.orderId(),
                TenantSettlementEvent.TOPIC, "TENANT_SETTLEMENT_REQUESTED", delivery.payload()));
        int attempts = delivery.retryCount() + 1;
        long delay = Math.min(properties.maxBackoff().toMillis(), Math.round(properties.initialBackoff().toMillis()
                * Math.pow(properties.backoffMultiplier(), attempts - 1)));
        if (!deliveries.finish(delivery, result, attempts >= properties.maxRetryCount(), delay)) {
            log.info("event=tenant_settlement_lease_lost outboxId={}", delivery.id());
        }
        return true;
    }
}
