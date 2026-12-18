package io.github.gseobi.commerce.orchestration.infrastructure.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("${app.tenant-settlement.enabled:false} or ${app.tenant-stock-shortage.enabled:false}")
class TenantConsumerConfiguration {

    @Bean
    DefaultErrorHandler tenantConsumerErrorHandler(JdbcTemplate jdbc) {
        // One consumer group per topic. Never persist raw values, headers or exception messages.
        var handler = new DefaultErrorHandler((record, exception) -> {
            Throwable cause = exception.getCause() == null ? exception : exception.getCause();
            jdbc.update("""
                    insert into tenant_consumer_failures(topic, partition_id, record_offset, failure_type)
                    values (?, ?, ?, left(?, 255)) on conflict do nothing
                    """, record.topic(), record.partition(), record.offset(), cause.getClass().getName());
        }, new FixedBackOff(1000L, 2L));
        handler.addNotRetryableExceptions(JsonProcessingException.class);
        return handler;
    }
}
