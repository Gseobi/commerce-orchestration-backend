package io.github.gseobi.commerce.orchestration.payment.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.channel.ChannelOption;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

final class ProviderHttp {
    private final ObjectMapper mapper;
    private final WebClient client;

    ProviderHttp(ObjectMapper mapper) {
        this.mapper = mapper;
        var transport = HttpClient.create().disableRetry(true).followRedirect(false)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 3000).responseTimeout(Duration.ofSeconds(10));
        client = WebClient.builder().clientConnector(new ReactorClientHttpConnector(transport))
                .codecs(c -> c.defaultCodecs().maxInMemorySize(131072)).build();
    }

    void confirm(ContractRoutes.Route route, String secret, String paymentKey) {
        client.post().uri("https://api.tosspayments.com/v1/payments/confirm")
                .headers(h -> h.setBasicAuth(secret, "", StandardCharsets.UTF_8))
                .header("Idempotency-Key", route.request().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("paymentKey", paymentKey, "orderId", route.request().toString(),
                        "amount", route.amount().longValueExact()))
                .exchangeToMono(response -> response.releaseBody()).block(Duration.ofSeconds(15));
    }

    Optional<JsonNode> lookup(ContractRoutes.Route route, String secret) {
        WebClient.RequestHeadersSpec<?> request = switch (route.scope().provider()) {
            case "toss-payments" -> client.get()
                    .uri("https://api.tosspayments.com/v1/payments/orders/{id}", route.request())
                    .headers(h -> h.setBasicAuth(secret, "", StandardCharsets.UTF_8));
            case "portone-v2" -> client.get()
                    .uri("https://api.portone.io/payments/{id}?storeId={store}", route.request(), route.setting("STORE_ID"))
                    .header(HttpHeaders.AUTHORIZATION, "PortOne " + secret);
            default -> throw new IllegalArgumentException("Unsupported payment provider");
        };
        byte[] body = request.exchangeToMono(response -> response.statusCode().value() == 200
                ? response.bodyToMono(byte[].class) : response.releaseBody().then(Mono.<byte[]>empty()))
                .block(Duration.ofSeconds(15));
        if (body == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(mapper.readTree(body));
        } catch (IOException malformed) {
            return Optional.empty();
        }
    }
}
