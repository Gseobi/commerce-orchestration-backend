package io.github.gseobi.commerce.orchestration.payment.provider;

import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.Candidate;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * One in-memory verifier per synthetic merchant. Signs a notification to recheck a payment,
 * never proof of approval. No production registration, provider protocol or payment mutation.
 */
final class SyntheticPaymentCallbackVerifier {
    enum Result { FIRST_SEEN, DUPLICATE, REJECTED, BUSY }

    private static final int WINDOW_SECONDS = 300;
    private static final int MAX_EVENTS = 1024;

    private final long merchantId;
    private final Clock clock;
    private final SecretKeySpec key;
    private final Map<UUID, Receipt> seen = new HashMap<>();

    SyntheticPaymentCallbackVerifier(long merchantId, Clock clock, byte[] secret) {
        if (merchantId <= 0 || clock == null || secret == null || secret.length < 32) {
            throw new IllegalArgumentException("Invalid synthetic callback configuration");
        }
        this.merchantId = merchantId;
        this.clock = clock;
        this.key = new SecretKeySpec(secret, "HmacSHA256");
    }

    // Reconstruct from the trusted local payment rather than consuming callback-supplied fields.
    synchronized Result verify(Candidate expected, UUID event, long issuedAt, byte[] signature) {
        long now = clock.instant().getEpochSecond();
        if (expected == null || expected.merchantId() != merchantId || expected.orderId() <= 0
                || expected.paymentId() <= 0 || !"KRW".equals(expected.currency()) || expected.amount() == null
                || expected.amount().signum() <= 0 || event == null || issuedAt < now - WINDOW_SECONDS
                || issuedAt > now || signature == null || signature.length != 32) {
            return Result.REJECTED;
        }
        long won;
        try {
            won = expected.amount().longValueExact();
        } catch (ArithmeticException invalidAmount) {
            return Result.REJECTED;
        }
        String body = "synthetic-recheck-v1|" + merchantId + "|" + expected.orderId() + "|"
                + expected.paymentId() + "|" + won + "|KRW|" + event + "|" + issuedAt;
        byte[] digest = authenticate(body);
        if (!MessageDigest.isEqual(digest, signature)) {
            return Result.REJECTED;
        }
        Receipt previous = seen.get(event);
        if (previous != null && previous.expiresAt() >= now) {
            return MessageDigest.isEqual(previous.digest(), digest) ? Result.DUPLICATE : Result.REJECTED;
        }
        if (seen.size() >= MAX_EVENTS) {
            seen.values().removeIf(receipt -> receipt.expiresAt() < now);
            if (seen.size() >= MAX_EVENTS) {
                return Result.BUSY;
            }
        }
        seen.put(event, new Receipt(issuedAt + WINDOW_SECONDS, digest));
        return Result.FIRST_SEEN;
    }

    private byte[] authenticate(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("Synthetic verifier unavailable", unavailable);
        }
    }

    private record Receipt(long expiresAt, byte[] digest) {}
}
