package io.github.gseobi.commerce.orchestration.order.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One observation per command, including replay, completed with the enclosing transaction. */
@Component
class OrderCommandMetrics {
    private final Counter fast;
    private final Counter slow;
    private final Counter failed;

    OrderCommandMetrics(MeterRegistry registry) {
        fast = registry.counter("commerce.order.commands", "outcome", "fast");
        slow = registry.counter("commerce.order.commands", "outcome", "slow");
        failed = registry.counter("commerce.order.commands", "outcome", "failed");
    }

    void begin() {
        long start = System.nanoTime();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                record(status == STATUS_COMMITTED, System.nanoTime() - start);
            }
        });
    }

    void record(boolean committed, long elapsedNanos) {
        if (!committed) {
            failed.increment();
        } else if (elapsedNanos <= TimeUnit.SECONDS.toNanos(1)) {
            fast.increment();
        } else {
            slow.increment();
        }
    }
}
