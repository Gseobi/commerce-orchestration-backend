package io.github.gseobi.commerce.orchestration.config;

import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class SchedulerPressureTest {
    @AutoClose
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    void measuresHeadOfLineDelayAndProvesIndependentProgress() throws Exception {
        var config = new SchedulingConfig();
        var settlement = config.settlementScheduler();
        var shortage = config.shortageScheduler();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);

        try {
            settlement.bindTo(registry);
            settlement.initialize();
            shortage.initialize();
            var busy = registry.get("commerce.scheduler.busy").tag("pool", "settlement-relay").functionCounter();

            // Warm both workers so thread creation is outside the samples.
            submissionDelay(settlement).get(5, SECONDS);
            submissionDelay(shortage).get(5, SECONDS);
            long normal = submissionDelay(settlement).get(5, SECONDS);
            long start = System.nanoTime();
            double before = busy.count();
            var blocker = settlement.submit(() -> {
                entered.countDown();
                return release.await(15, SECONDS);
            });
            assertThat(entered.await(5, SECONDS)).isTrue();
            var queued = submissionDelay(settlement);
            long isolated = submissionDelay(shortage).get(5, SECONDS);

            // Hold through a known interval, without setting a machine-specific latency threshold.
            assertThat(release.await(100, TimeUnit.MILLISECONDS)).isFalse();
            assertThat(queued.isDone()).isFalse();
            assertThat(busy.count()).isGreaterThan(before);
            release.countDown();
            assertThat(blocker.get(5, SECONDS)).isTrue();
            long blocked = queued.get(5, SECONDS);
            long occupied = (long) ((busy.count() - before) * 1_000_000);
            long window = NANOSECONDS.toMicros(System.nanoTime() - start);
            long recovery = submissionDelay(settlement).get(5, SECONDS);
            assertThat(blocked).isGreaterThanOrEqualTo(100_000L);
            assertThat(occupied).isBetween(100_000L, window);
            System.out.printf(Locale.ROOT, "PROBE_SCHED %d %d %d %d %d %d%n",
                    normal, blocked, isolated, recovery, occupied, window);
        } finally {
            release.countDown();
            settlement.destroy();
            shortage.destroy();
        }
    }

    private static Future<Long> submissionDelay(MeasuredScheduler scheduler) {
        long submitted = System.nanoTime();
        return scheduler.submit(() -> NANOSECONDS.toMicros(System.nanoTime() - submitted));
    }
}
