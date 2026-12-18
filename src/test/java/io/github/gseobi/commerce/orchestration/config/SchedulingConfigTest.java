package io.github.gseobi.commerce.orchestration.config;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

class SchedulingConfigTest {
    @Test
    void createsOnlyEnabledWorkerPools() {
        var runner = new ApplicationContextRunner().withUserConfiguration(SchedulingConfig.class);
        runner.run(ctx -> assertThat(ctx.getBeansOfType(ThreadPoolTaskScheduler.class)).containsOnlyKeys("taskScheduler"));
        runner.withPropertyValues("app.tenant-settlement.enabled=true", "app.tenant-stock-shortage.enabled=true",
                "app.stock-webhook.enabled=true").run(ctx -> {
                    var pools = ctx.getBeansOfType(ThreadPoolTaskScheduler.class);
                    assertThat(pools).containsOnlyKeys("taskScheduler", "settlementScheduler",
                            "shortageScheduler", "webhookScheduler");
                    pools.values().forEach(pool ->
                            assertThat(pool.getScheduledThreadPoolExecutor().getCorePoolSize()).isOne());
                });
    }
}
