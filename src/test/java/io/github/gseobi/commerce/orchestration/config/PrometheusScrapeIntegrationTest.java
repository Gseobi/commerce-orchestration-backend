package io.github.gseobi.commerce.orchestration.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest(properties = {"app.observability.enabled=true", "app.observability.port=0"})
@DirtiesContext
class PrometheusScrapeIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void scrapesApplicationAndObservesCounterChange(@Autowired LoopbackMetrics endpoint,
            @Autowired MeterRegistry registry) throws Exception {
        int port = endpoint.address().getPort();
        org.testcontainers.Testcontainers.exposeHostPorts(port);
        String config = """
                global:
                  scrape_interval: 1s
                  scrape_timeout: 900ms
                scrape_configs:
                  - job_name: commerce
                    static_configs:
                      - targets: ['host.testcontainers.internal:%d']
                """.formatted(port);
        try (var prometheus = new GenericContainer<>("prom/prometheus:v3.5.0")
                .withCopyToContainer(Transferable.of(config.getBytes(StandardCharsets.UTF_8), 0644),
                        "/etc/prometheus/prometheus.yml")
                .withExposedPorts(9090)
                .waitingFor(Wait.forHttp("/-/ready"));
                var http = HttpClient.newHttpClient()) {
            prometheus.start();
            String query = URLEncoder.encode("{job=\"commerce\"}", StandardCharsets.UTF_8);
            URI uri = new URI("http", null, prometheus.getHost(), prometheus.getMappedPort(9090),
                    "/", null, null).resolve("/api/v1/query?query=" + query);
            var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(3)).GET().build();
            assertScrape(http, request, 0);
            registry.counter("commerce.outbox.publish.failure", "topic", "private-topic").increment(3);
            assertScrape(http, request, 3);
        }
    }

    private static void assertScrape(HttpClient http, HttpRequest request, int failures) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(300)).untilAsserted(() -> {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).doesNotContain("private-topic");
            var names = new HashSet<String>();
            for (var row : JSON.readTree(response.body()).at("/data/result")) {
                String name = row.at("/metric/__name__").asText();
                if (name.equals("commerce_kafka_publish_total") &&
                        !"failure".equals(row.at("/metric/outcome").asText())) {
                    continue;
                }
                names.add(name);
                double value = Double.parseDouble(row.at("/value/1").asText());
                if (name.equals("up")) {
                    assertThat(value).isEqualTo(1.0);
                } else if (name.equals("commerce_kafka_publish_total")) {
                    assertThat(value).isEqualTo((double) failures);
                }
            }
            assertThat(names).contains("up", "commerce_jvm_heap_used_bytes", "commerce_jvm_heap_max_bytes",
                    "commerce_jvm_gc_seconds_total", "commerce_scheduler_busy_seconds_total",
                    "commerce_order_commands_total", "commerce_db_active", "commerce_db_max", "commerce_db_pending", "commerce_kafka_publish_total");
        });
    }
}
