package io.github.gseobi.commerce.orchestration.config;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Opt-in Prometheus text endpoint. Never expose arbitrary meter names, tags or payloads. */
@Component
@ConditionalOnProperty(name = "app.observability.enabled", havingValue = "true")
final class LoopbackMetrics implements AutoCloseable {
    private static final Set<String> POOLS = Set.of("maintenance", "settlement-relay", "shortage-relay", "stock-webhook");
    private final MeterRegistry registry;
    private final DataSource dataSource;
    private final HttpServer server;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4), Thread.ofPlatform().daemon().name("commerce-scrape").factory());

    LoopbackMetrics(MeterRegistry registry, DataSource dataSource,
            @Value("${app.observability.port:9464}") int port) throws IOException {
        this.registry = registry;
        this.dataSource = dataSource;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 8);
        server.createContext("/metrics", this::serve);
        server.setExecutor(executor);
        server.start();
    }

    InetSocketAddress address() {
        return server.getAddress();
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"/metrics".equals(exchange.getRequestURI().getRawPath())) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "GET");
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            var bytes = snapshot().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain; version=0.0.4; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private String snapshot() {
        var text = new StringBuilder();
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        text.append("commerce_jvm_heap_used_bytes ").append(heap.getUsed()).append('\n');
        if (heap.getMax() > 0) {
            text.append("commerce_jvm_heap_max_bytes ").append(heap.getMax()).append('\n');
        }
        long gc = ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(bean -> Math.max(0, bean.getCollectionTime())).sum();
        text.append("commerce_jvm_gc_seconds_total ").append(gc / 1000.0).append('\n');
        for (String pool : POOLS) {
            var busy = registry.find("commerce.scheduler.busy").tag("pool", pool).functionCounter();
            if (busy != null) {
                text.append("commerce_scheduler_busy_seconds_total{pool=\"").append(pool)
                        .append("\"} ").append(busy.count()).append('\n');
            }
        }
        if (dataSource instanceof HikariDataSource hikari) {
            var stats = hikari.getHikariPoolMXBean();
            if (stats != null) {
                text.append("commerce_db_pending{pool=\"primary\"} ").append(stats.getThreadsAwaitingConnection()).append('\n');
                text.append("commerce_db_active{pool=\"primary\"} ").append(stats.getActiveConnections()).append('\n');
                text.append("commerce_db_max{pool=\"primary\"} ").append(hikari.getMaximumPoolSize()).append('\n');
            }
        }
        for (String outcome : new String[]{"success", "failure"}) {
            double count = registry.find("commerce.outbox.publish." + outcome).counters().stream()
                    .mapToDouble(Counter::count).sum();
            text.append("commerce_kafka_publish_total{outcome=\"").append(outcome)
                    .append("\"} ").append(count).append('\n');
        }
        for (String outcome : new String[]{"fast", "slow", "failed"}) {
            var counter = registry.find("commerce.order.commands").tag("outcome", outcome).counter();
            if (counter != null) {
                text.append("commerce_order_commands_total{outcome=\"").append(outcome)
                        .append("\"} ").append(counter.count()).append('\n');
            }
        }
        return text.toString();
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
