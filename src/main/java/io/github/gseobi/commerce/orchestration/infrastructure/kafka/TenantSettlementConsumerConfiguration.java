package io.github.gseobi.commerce.orchestration.infrastructure.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.tenant-settlement.enabled", havingValue = "true")
class TenantSettlementConsumerConfiguration {

    @Bean
    DefaultErrorHandler tenantSettlementErrorHandler() {
        var handler = new DefaultErrorHandler(new FixedBackOff(1000L, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(JsonProcessingException.class);
        return handler;
    }
}
