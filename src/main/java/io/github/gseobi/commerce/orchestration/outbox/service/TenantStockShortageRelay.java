package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.config.OutboxProperties;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxEventPublisher;
import org.springframework.stereotype.Service;

@Service
class TenantStockShortageRelay extends TenantDeliveryRelay {

    TenantStockShortageRelay(TenantStockShortageDeliveryStore deliveries, OutboxEventPublisher publisher,
            OutboxProperties properties) {
        super(deliveries, publisher, properties);
    }
}
