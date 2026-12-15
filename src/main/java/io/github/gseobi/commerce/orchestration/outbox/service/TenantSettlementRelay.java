package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.config.OutboxProperties;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxEventPublisher;
import org.springframework.stereotype.Service;

@Service
class TenantSettlementRelay extends TenantDeliveryRelay {

    TenantSettlementRelay(TenantSettlementDeliveryStore deliveries, OutboxEventPublisher publisher,
            OutboxProperties properties) {
        super(deliveries, publisher, properties);
    }
}
