package io.github.gseobi.commerce.orchestration.config;

import static org.assertj.core.api.Assertions.assertThat;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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

    @Test
    void includesBlockedTimeBeforeCompletionAndStopsCountingWhenIdle() throws Exception {
        var scheduler = new MeasuredScheduler("maintenance-");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var registry = new SimpleMeterRegistry();
        try {
            scheduler.bindTo(registry);
            scheduler.initialize();
            var busy = registry.get("commerce.scheduler.busy").tag("pool", "maintenance").functionCounter();
            assertThat(busy.count()).isZero();
            var result = scheduler.submit(() -> {
                entered.countDown();
                release.await(10, TimeUnit.SECONDS);
                return true;
            });
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            double active = busy.count();
            assertThat(active).isPositive();
            release.countDown();
            result.get(5, TimeUnit.SECONDS);
            scheduler.getScheduledThreadPoolExecutor().shutdown();
            assertThat(scheduler.getScheduledThreadPoolExecutor().awaitTermination(5, TimeUnit.SECONDS)).isTrue();
            double completed = busy.count();
            assertThat(completed).isGreaterThanOrEqualTo(active);
            assertThat(busy.count()).isEqualTo(completed);
        } finally {
            release.countDown();
            scheduler.destroy();
            registry.close();
        }
    }
}
