package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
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

    @Test
    void blockedBorrowersDrainAndPoolRemainsUsable() throws Exception {
        var config = new HikariConfig();
        config.setJdbcUrl(DB.getJdbcUrl());
        config.setUsername(DB.getUsername());
        config.setPassword(DB.getPassword());
        config.setMaximumPoolSize(2);
        config.setConnectionTimeout(10_000);
        config.addDataSourceProperty("socketTimeout", "10");

        try (var pool = new HikariDataSource(config);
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
