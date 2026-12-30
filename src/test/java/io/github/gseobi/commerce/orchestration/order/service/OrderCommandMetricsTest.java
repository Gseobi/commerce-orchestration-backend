package io.github.gseobi.commerce.orchestration.order.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class OrderCommandMetricsTest {
    @Test
    void recordsOnlyOneOutcomePerCommandAtLatencyBoundary() {
        var registry = new SimpleMeterRegistry();
        try {
            var metrics = new OrderCommandMetrics(registry);
            metrics.record(true, 1_000_000_000L);
            metrics.record(true, 1_000_000_001L);
            metrics.record(false, 5L);
            for (String outcome : new String[]{"fast", "slow", "failed"}) {
                assertThat(registry.get("commerce.order.commands").tag("outcome", outcome).counter().count())
                        .isEqualTo(1.0);
            }
        } finally {
            registry.close();
        }
    }
}
