package io.github.gseobi.commerce.orchestration.infrastructure.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.settlement.api.TenantSettlementRequests;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.tenant-settlement.enabled", havingValue = "true")
class TenantSettlementListener {

    private final ObjectMapper mapper;
    private final TenantSettlementRequests settlements;

    @KafkaListener(topics = TenantSettlementEvent.TOPIC, groupId = "commerce-tenant-settlement",
            properties = {"auto.offset.reset=earliest", "enable.auto.commit=false"})
    public void receive(String payload) throws JsonProcessingException {
        TenantSettlementEvent event = mapper.readValue(payload, TenantSettlementEvent.class);
        settlements.request(event.merchantId(), event.orderId());
    }
}
