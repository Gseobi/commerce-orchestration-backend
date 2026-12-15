package io.github.gseobi.commerce.orchestration.outbox.service;

import io.github.gseobi.commerce.orchestration.outbox.api.TenantStockShortageEvent;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class TenantStockShortageDeliveryStore extends TenantDeliveryStore {

    TenantStockShortageDeliveryStore(JdbcTemplate jdbc,
            @Value("${app.tenant-stock-shortage.lease:90s}") Duration lease) {
        super(jdbc, lease, TenantStockShortageEvent.TOPIC, TenantStockShortageEvent.TYPE);
    }
}
