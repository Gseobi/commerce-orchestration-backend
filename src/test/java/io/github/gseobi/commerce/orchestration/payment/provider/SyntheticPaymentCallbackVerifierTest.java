package io.github.gseobi.commerce.orchestration.payment.provider;

import static io.github.gseobi.commerce.orchestration.payment.provider.SyntheticPaymentCallbackVerifier.Result.*;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.Candidate;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class SyntheticPaymentCallbackVerifierTest {
    private static final long NOW = 1_800_000_000L;
    private static final UUID EVENT = new UUID(1, 2);
    private static final byte[] SECRET = new byte[32];
    private static final Candidate PAYMENT = new Candidate(1, 2, 3, new BigDecimal("400.00"), "KRW");
    private final SyntheticPaymentCallbackVerifier verifier = new SyntheticPaymentCallbackVerifier(
            1, Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC), SECRET, new TestReceipts());

    @Test
    void invalidSignatureAndBindingMismatchDoNotReserveEvent() throws Exception {
        byte[] signed = sign(EVENT, NOW, 400);
        assertThat(verifier.verify(PAYMENT, EVENT, NOW, new byte[32])).isEqualTo(REJECTED);
        assertThat(verifier.verify(PAYMENT, new UUID(2, 3), NOW, signed)).isEqualTo(REJECTED);
        for (var other : new Candidate[]{
                new Candidate(9, 2, 3, PAYMENT.amount(), "KRW"),
                new Candidate(1, 4, 3, PAYMENT.amount(), "KRW"),
                new Candidate(1, 2, 4, PAYMENT.amount(), "KRW"),
                new Candidate(1, 2, 3, BigDecimal.ONE, "KRW"),
                new Candidate(1, 2, 3, new BigDecimal("400.1"), "KRW"),
                new Candidate(1, 2, 3, PAYMENT.amount(), "USD")}) {
            assertThat(verifier.verify(other, EVENT, NOW, signed)).isEqualTo(REJECTED);
        }
        assertThat(verifier.verify(PAYMENT, EVENT, NOW, signed)).isEqualTo(FIRST_SEEN);
        var changed = new Candidate(1, 2, 3, BigDecimal.ONE, "KRW");
        assertThat(verifier.verify(changed, EVENT, NOW, sign(EVENT, NOW, 1))).isEqualTo(REJECTED);
        assertThat(verifier.verify(PAYMENT, EVENT, NOW, signed)).isEqualTo(DUPLICATE);
    }

    @Test
    void enforcesSignedTimeWindow() throws Exception {
        for (long timestamp : new long[]{NOW - 301, NOW + 1, Long.MIN_VALUE}) {
            assertThat(verifier.verify(PAYMENT, EVENT, timestamp, sign(EVENT, timestamp, 400))).isEqualTo(REJECTED);
        }
        assertThat(verifier.verify(PAYMENT, EVENT, NOW, sign(EVENT, NOW - 300, 400))).isEqualTo(REJECTED);
        assertThat(verifier.verify(PAYMENT, EVENT, NOW - 300, sign(EVENT, NOW - 300, 400))).isEqualTo(FIRST_SEEN);
    }

    @Test
    void concurrentDeliveryHasOneWinner() throws Exception {
        byte[] signature = sign(EVENT, NOW, 400);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> verifier.verify(PAYMENT, EVENT, NOW, signature));
            var second = workers.submit(() -> verifier.verify(PAYMENT, EVENT, NOW, signature));
            assertThat(java.util.List.of(first.get(), second.get())).containsExactlyInAnyOrder(FIRST_SEEN, DUPLICATE);
        }
    }

    @Test
    void refusesOverflowWithoutEvictingLiveReceipts() throws Exception {
        for (int i = 0; i < 1024; i++) {
            var id = new UUID(0, i);
            assertThat(verifier.verify(PAYMENT, id, NOW, sign(id, NOW, 400))).isEqualTo(FIRST_SEEN);
        }
        assertThat(verifier.verify(PAYMENT, EVENT, NOW, sign(EVENT, NOW, 400))).isEqualTo(BUSY);
        var original = new UUID(0, 0);
        assertThat(verifier.verify(PAYMENT, original, NOW, sign(original, NOW, 400))).isEqualTo(DUPLICATE);
    }

    private static byte[] sign(UUID id, long timestamp, long amount) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET, "HmacSHA256"));
        String body = "synthetic-recheck-v1|1|2|3|" + amount + "|KRW|" + id + "|" + timestamp;
        return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
    }

    private static final class TestReceipts implements SyntheticPaymentCallbackVerifier.Receipts {
        private final java.util.Map<UUID, byte[]> events = new java.util.HashMap<>();

        @Override
        public synchronized SyntheticPaymentCallbackVerifier.Result reserve(long merchant, UUID event,
                long issuedAt, long cutoff, byte[] hash) {
            if (events.containsKey(event)) {
                return java.util.Arrays.equals(events.get(event), hash) ? DUPLICATE : REJECTED;
            }
            if (events.size() >= SyntheticPaymentCallbackVerifier.MAX_EVENTS) {
                return BUSY;
            }
            events.put(event, hash);
            return FIRST_SEEN;
        }
    }
}
