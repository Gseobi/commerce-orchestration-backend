package io.github.gseobi.commerce.orchestration.notification.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.stock-webhook.enabled", havingValue = "true")
class StockWebhookScheduler {
    private final StockWebhookStore store;
    private final HttpClient client;
    private final long merchant;
    private final URI endpoint;
    private final String token;
    private final String destination;

    @Autowired
    StockWebhookScheduler(StockWebhookStore store, @Value("${app.stock-webhook.merchant-id}") long merchant,
            @Value("${app.stock-webhook.url}") URI endpoint, @Value("${app.stock-webhook.token}") String token) {
        this(store, merchant, endpoint, token, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    StockWebhookScheduler(StockWebhookStore store, long merchant, URI endpoint, String token, HttpClient client) {
        if (merchant <= 0 || !"https".equalsIgnoreCase(endpoint.getScheme()) || endpoint.getHost() == null
                || endpoint.getUserInfo() != null || endpoint.getFragment() != null || endpoint.getQuery() != null
                || !token.matches("[A-Za-z0-9._~+/-]+=*")) {
            throw new IllegalArgumentException("Invalid stock webhook configuration");
        }
        this.store = store;
        this.client = client;
        this.merchant = merchant;
        this.endpoint = endpoint;
        this.token = token;
        try {
            destination = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(endpoint.toASCIIString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Scheduled(scheduler = "webhookScheduler", fixedDelayString = "${app.stock-webhook.delay:5s}")
    public void dispatch() {
        store.expireClaims(merchant);
        for (int i = 0; i < 20 && !Thread.currentThread().isInterrupted(); i++) {
            var pending = store.claim(merchant, destination);
            if (pending.isEmpty()) {
                return;
            }
            var claim = pending.get();
            store.finish(claim, send(claim));
        }
    }

    private int send(StockWebhookStore.Claim claim) {
        try {
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + token)
                    .header("Idempotency-Key", "stock-" + merchant + "-" + claim.movementId())
                    .POST(HttpRequest.BodyPublishers.ofString(claim.payload())).build();
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return 0;
        } catch (IOException | RuntimeException ex) {
            return 0;
        }
    }
}
