package io.github.gseobi.commerce.orchestration.infrastructure.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.github.gseobi.commerce.orchestration.notification.api.TenantStockShortageNotifications;
import io.github.gseobi.commerce.orchestration.notification.api.TenantStockShortageNotifications.Crossing;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantStockShortageEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.tenant-stock-shortage.enabled", havingValue = "true")
class TenantStockShortageListener {

    private final ObjectReader reader;
    private final TenantStockShortageNotifications notifications;

    TenantStockShortageListener(ObjectMapper mapper, TenantStockShortageNotifications notifications) {
        this.reader = mapper.readerFor(TenantStockShortageEvent.class)
                .with(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                        DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
        this.notifications = notifications;
    }

    @KafkaListener(topics = TenantStockShortageEvent.TOPIC, groupId = "commerce-tenant-stock-shortage",
            properties = {"auto.offset.reset=earliest", "enable.auto.commit=false"})
    public void receive(String payload) throws JsonProcessingException {
        if (payload == null) {
            throw new IllegalArgumentException("Missing stock event");
        }
        TenantStockShortageEvent event = reader.readValue(payload);
        if (event == null) {
            throw new IllegalArgumentException("Missing stock event");
        }
        notifications.accept(new Crossing(event.merchantId(), event.storeId(), event.orderId(), event.skuId(),
                    event.movementId(), event.threshold(), event.availableBefore(), event.availableAfter()));
    }
}
