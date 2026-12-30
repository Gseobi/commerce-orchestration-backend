package io.github.gseobi.commerce.orchestration.infrastructure.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.notification.api.TenantStockShortageNotifications;
import io.github.gseobi.commerce.orchestration.notification.api.TenantStockShortageNotifications.Crossing;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantStockShortageEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.tenant-stock-shortage.enabled", havingValue = "true")
class TenantStockShortageListener {

    private final ObjectMapper mapper;
    private final TenantStockShortageNotifications notifications;

    TenantStockShortageListener(ObjectMapper mapper, TenantStockShortageNotifications notifications) {
        this.mapper = mapper;
        this.notifications = notifications;
    }

    @KafkaListener(topics = TenantStockShortageEvent.TOPIC, groupId = "commerce-tenant-stock-shortage",
            properties = {"auto.offset.reset=earliest", "enable.auto.commit=false"})
    public void receive(String payload) throws JsonProcessingException {
        var event = TenantEventReader.read(mapper, payload, TenantStockShortageEvent.class);
        notifications.accept(new Crossing(event.merchantId(), event.storeId(), event.orderId(), event.skuId(),
                    event.movementId(), event.threshold(), event.availableBefore(), event.availableAfter()));
    }
}
