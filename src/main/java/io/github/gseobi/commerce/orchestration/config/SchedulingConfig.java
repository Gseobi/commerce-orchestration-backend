package io.github.gseobi.commerce.orchestration.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SchedulingConfig {
    @Bean
    @Primary
    ThreadPoolTaskScheduler taskScheduler() {
        return scheduler("maintenance-");
    }

    @Bean
    @ConditionalOnProperty(name = "app.tenant-settlement.enabled", havingValue = "true")
    ThreadPoolTaskScheduler settlementScheduler() {
        return scheduler("settlement-relay-");
    }

    @Bean
    @ConditionalOnProperty(name = "app.tenant-stock-shortage.enabled", havingValue = "true")
    ThreadPoolTaskScheduler shortageScheduler() {
        return scheduler("shortage-relay-");
    }

    @Bean
    @ConditionalOnProperty(name = "app.stock-webhook.enabled", havingValue = "true")
    ThreadPoolTaskScheduler webhookScheduler() {
        return scheduler("stock-webhook-");
    }

    private static ThreadPoolTaskScheduler scheduler(String prefix) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix(prefix);
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
