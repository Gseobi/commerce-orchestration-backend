package io.github.gseobi.commerce.orchestration.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("test")
@SpringBootTest(properties = {"app.observability.enabled=true", "app.observability.port=0"})
class LoopbackMetricsTest {
    @Test
    void exposesOnlyKnownSeriesOnLoopback(@Autowired LoopbackMetrics endpoint,
            @Autowired MeterRegistry registry) throws Exception {
        assertThat(endpoint.address().getAddress().isLoopbackAddress()).isTrue();
        registry.counter("commerce.outbox.publish.failure", "topic", "private-topic").increment();
        registry.counter("sensitive.counter").increment();
        var url = URI.create("http://127.0.0.1:" + endpoint.address().getPort() + "/metrics");
        try (var client = HttpClient.newHttpClient()) {
            var get = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(5)).GET().build();
            var response = client.send(get, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("commerce_jvm_heap_used_bytes ", "commerce_jvm_heap_max_bytes ",
                    "commerce_jvm_gc_seconds_total ", "commerce_scheduler_busy_seconds_total{pool=\"maintenance\"}",
                    "commerce_db_pending{pool=\"primary\"}", "commerce_db_active{pool=\"primary\"}",
                    "commerce_db_max{pool=\"primary\"}", "commerce_kafka_publish_total{outcome=\"failure\"} 1.0")
                    .doesNotContain("private-topic", "sensitive.counter");
            assertThat(client.send(HttpRequest.newBuilder(url).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(405);
            assertThat(client.send(HttpRequest.newBuilder(url.resolve("/metrics/private")).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(404);
        }
    }
}
