package io.github.gseobi.commerce.orchestration.config;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Single-worker pool. Count occupied wall time, including blocked I/O and in-flight work. */
final class MeasuredScheduler extends ThreadPoolTaskScheduler implements MeterBinder {
    private final String pool;
    private long completedNanos;
    private long started;
    private boolean running;

    MeasuredScheduler(String prefix) {
        pool = prefix.substring(0, prefix.length() - 1);
        setThreadNamePrefix(prefix);
        setPoolSize(1);
        setRemoveOnCancelPolicy(true);
        setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        setWaitForTasksToCompleteOnShutdown(true);
        setAwaitTerminationSeconds(10);
    }

    @Override
    protected synchronized void beforeExecute(Thread thread, Runnable task) {
        super.beforeExecute(thread, task);
        started = System.nanoTime();
        running = true;
    }

    @Override
    protected synchronized void afterExecute(Runnable task, Throwable failure) {
        completedNanos += System.nanoTime() - started;
        running = false;
        super.afterExecute(task, failure);
    }

    private synchronized double busySeconds() {
        long current = running ? System.nanoTime() - started : 0;
        return (completedNanos + current) / 1_000_000_000.0;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        FunctionCounter.builder("commerce.scheduler.busy", this, MeasuredScheduler::busySeconds)
                .baseUnit("seconds").tag("pool", pool).register(registry);
    }
}
