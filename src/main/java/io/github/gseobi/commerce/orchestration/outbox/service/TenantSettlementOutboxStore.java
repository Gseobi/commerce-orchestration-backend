package io.github.gseobi.commerce.orchestration.outbox.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementOutbox;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
class TenantSettlementOutboxStore implements TenantSettlementOutbox {

    private static final String EVENT_TYPE = "TENANT_SETTLEMENT_REQUESTED";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(TenantSettlementEvent event) {
        jdbc.update("""
                insert into outbox_events
                    (ownership_mode, merchant_id, order_id, topic, event_type, payload, status, created_at, updated_at)
                values ('TENANT', ?, ?, ?, ?, ?, 'READY', current_timestamp, current_timestamp)
                """, event.merchantId(), event.orderId(), TenantSettlementEvent.TOPIC, EVENT_TYPE, serialize(event));
    }

    private String serialize(TenantSettlementEvent event) {
        try {
            return mapper.writeValueAsString(event);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize settlement request", exception);
        }
    }
}
