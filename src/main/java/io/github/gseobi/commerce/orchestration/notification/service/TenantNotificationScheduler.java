package io.github.gseobi.commerce.orchestration.notification.service;

import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationTransport;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.tenant-notification.enabled", havingValue = "true")
class TenantNotificationScheduler {

    private static final int BATCH_SIZE = 20;

    private final TenantNotificationDeliveryStore store;
    private final TenantNotificationWorker worker;
    private final TenantNotificationTransport transport;

    @Scheduled(fixedDelayString = "${app.tenant-notification.fixed-delay:5s}")
    public void processPendingDeliveries() {
        store.expireClaims(BATCH_SIZE);
        for (int i = 0; i < BATCH_SIZE; i++) {
            if (!worker.processNext(transport)) {
                return;
            }
        }
    }
}
