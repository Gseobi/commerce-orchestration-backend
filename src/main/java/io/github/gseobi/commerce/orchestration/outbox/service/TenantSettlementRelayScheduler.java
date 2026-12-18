package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.config.OutboxProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.tenant-settlement.enabled", havingValue = "true")
class TenantSettlementRelayScheduler {

    private final OutboxProperties properties;
    private final TenantSettlementRelay relay;

    @Scheduled(scheduler = "settlementScheduler", fixedDelayString = "${app.outbox.publish-fixed-delay}")
    public void publishReadyEvents() {
        for (int attempt = 0; attempt < properties.batchSize() && !Thread.currentThread().isInterrupted(); attempt++) {
            if (!relay.publishNext()) {
                return;
            }
        }
    }
}
