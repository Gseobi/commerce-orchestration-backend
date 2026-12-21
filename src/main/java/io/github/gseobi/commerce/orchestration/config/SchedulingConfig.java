package io.github.gseobi.commerce.orchestration.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SchedulingConfig {
    @Bean
    @Primary
    MeasuredScheduler taskScheduler() {
        return new MeasuredScheduler("maintenance-");
    }

    @Bean
    @ConditionalOnProperty(name = "app.tenant-settlement.enabled", havingValue = "true")
    MeasuredScheduler settlementScheduler() {
        return new MeasuredScheduler("settlement-relay-");
    }

    @Bean
    @ConditionalOnProperty(name = "app.tenant-stock-shortage.enabled", havingValue = "true")
    MeasuredScheduler shortageScheduler() {
        return new MeasuredScheduler("shortage-relay-");
    }

    @Bean
    @ConditionalOnProperty(name = "app.stock-webhook.enabled", havingValue = "true")
    MeasuredScheduler webhookScheduler() {
        return new MeasuredScheduler("stock-webhook-");
    }
}
