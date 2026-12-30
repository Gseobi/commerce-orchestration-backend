package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
class PoolPressureIntegrationTest {
    private static final int WAITERS = 4;
    private static final int SAMPLES = WAITERS * 5;

    @Container
    private static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16-alpine");

    private static HikariDataSource openPool() {
        var config = new HikariConfig();
        config.setJdbcUrl(DB.getJdbcUrl());
        config.setUsername(DB.getUsername());
        config.setPassword(DB.getPassword());
        config.setMaximumPoolSize(2);
        config.setConnectionTimeout(10_000);
        config.addDataSourceProperty("socketTimeout", "10");

        return new HikariDataSource(config);
    }

    @Test
    void blockedBorrowersDrainAndPoolRemainsUsable() throws Exception {
        try (var pool = openPool();
                var workers = Executors.newFixedThreadPool(WAITERS)) {
            var stats = pool.getHikariPoolMXBean();
            // Force both physical connections to open before measuring acquisition.
            try (var first = pool.getConnection(); var second = pool.getConnection()) {
                assertThat(stats.getActiveConnections()).isEqualTo(2);
            }

            long normal = sequentialP95(pool);
            long[] blocked = new long[SAMPLES];
            int peak = 0;
            for (int offset = 0; offset < SAMPLES; offset += WAITERS) {
                var results = new ArrayList<Future<Long>>();
                try (var first = pool.getConnection(); var second = pool.getConnection()) {
                    for (int i = 0; i < WAITERS; i++) {
                        results.add(workers.submit(() -> borrowMicros(pool)));
                    }
                    // Hold the pool until all borrowers queue. This delay is part of the sample.
                    await().pollInterval(Duration.ofMillis(10)).atMost(Duration.ofSeconds(5))
                            .until(() -> stats.getThreadsAwaitingConnection() == WAITERS);
                    peak = Math.max(peak, stats.getThreadsAwaitingConnection());
                }
                for (int i = 0; i < WAITERS; i++) {
                    blocked[offset + i] = results.get(i).get(15, TimeUnit.SECONDS);
                }
                assertThat(stats.getThreadsAwaitingConnection()).isZero();
                assertThat(stats.getActiveConnections()).isZero();
            }

            long recovered = sequentialP95(pool);
            assertThat(stats.getActiveConnections()).isZero();
            assertThat(stats.getIdleConnections()).isEqualTo(2);
            assertThat(stats.getThreadsAwaitingConnection()).isZero();
            System.out.printf(Locale.ROOT, "PROBE_DB %d %d %d %d %d %d%n",
                    normal, p95(blocked), recovered, peak, stats.getActiveConnections(),
                    stats.getThreadsAwaitingConnection());
        }
    }

    @Test
    void sustainedQueriesDrainWorkersAndReturnAllConnections() throws Exception {
        int seconds = Integer.parseInt(System.getenv().getOrDefault("COMMERCE_SOAK_SECONDS", "5"));
        assertThat(seconds).as("COMMERCE_SOAK_SECONDS").isBetween(1, 3600);
        try (var pool = openPool(); var workers = Executors.newFixedThreadPool(WAITERS)) {
            var stats = pool.getHikariPoolMXBean();
            try (var first = pool.getConnection(); var second = pool.getConnection()) {
                assertThat(stats.getActiveConnections()).isEqualTo(2);
            }
            var before = JvmSample.read();
            long peakHeap = before.heapKiB();
            int peakThreads = 0;
            int peakActive = 0;
            int peakWaiters = 0;
            long start = System.nanoTime();
            long duration = TimeUnit.SECONDS.toNanos(seconds);
            var results = new ArrayList<Future<Long>>();
            try {
                for (int i = 0; i < WAITERS; i++) {
                    results.add(workers.submit(() -> {
                        long completed = 0;
                        while (System.nanoTime() - start < duration) {
                            borrowMicros(pool);
                            completed++;
                            // Bound query throughput and keep no per-query history.
                            Thread.sleep(5);
                        }
                        return completed;
                    }));
                }
                workers.shutdown();
                do {
                    peakHeap = Math.max(peakHeap, heapKiB());
                    peakThreads = Math.max(peakThreads, ManagementFactory.getThreadMXBean().getThreadCount());
                    peakActive = Math.max(peakActive, stats.getActiveConnections());
                    peakWaiters = Math.max(peakWaiters, stats.getThreadsAwaitingConnection());
                    Thread.sleep(100);
                } while (System.nanoTime() - start < duration);
                assertThat(workers.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
            } finally {
                workers.shutdownNow();
            }
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            long queries = 0;
            for (var result : results) {
                long completed = result.get();
                assertThat(completed).isPositive();
                queries += completed;
            }
            var after = JvmSample.read();
            long recovery = sequentialP95(pool);
            assertThat(stats.getActiveConnections()).isZero();
            assertThat(stats.getThreadsAwaitingConnection()).isZero();
            assertThat(stats.getTotalConnections()).isBetween(1, pool.getMaximumPoolSize());
            System.out.printf(Locale.ROOT, "PROBE_SOAK %d %d %d %d %d %d %d %d %d %d %d %d %d%n",
                    elapsed, queries, before.heapKiB(), Math.max(peakHeap, after.heapKiB()), after.heapKiB(),
                    after.count() - before.count(), after.millis() - before.millis(), peakThreads,
                    peakActive, peakWaiters, stats.getActiveConnections(), stats.getThreadsAwaitingConnection(),
                    recovery);
        }
    }

    private static long heapKiB() {
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / 1024;
    }

    private record JvmSample(long heapKiB, long count, long millis) {
        static JvmSample read() {
            long count = 0;
            long millis = 0;
            for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
                count += Math.max(0, collector.getCollectionCount());
                millis += Math.max(0, collector.getCollectionTime());
            }
            return new JvmSample(PoolPressureIntegrationTest.heapKiB(), count, millis);
        }
    }

    private static long sequentialP95(HikariDataSource pool) throws SQLException {
        long[] samples = new long[SAMPLES];
        for (int i = 0; i < samples.length; i++) {
            samples[i] = borrowMicros(pool);
        }
        return p95(samples);
    }

    private static long borrowMicros(HikariDataSource pool) throws SQLException {
        long start = System.nanoTime();
        try (var connection = pool.getConnection()) {
            long elapsed = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - start);
            try (var statement = connection.createStatement(); var rows = statement.executeQuery("select 1")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isOne();
            }
            return elapsed;
        }
    }

    private static long p95(long[] samples) {
        Arrays.sort(samples);
        return samples[(int) Math.ceil(samples.length * 0.95) - 1];
    }
}
