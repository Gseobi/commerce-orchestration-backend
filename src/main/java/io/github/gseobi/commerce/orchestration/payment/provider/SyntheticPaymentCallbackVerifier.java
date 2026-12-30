package io.github.gseobi.commerce.orchestration.payment.provider;

import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.Candidate;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * One verifier per synthetic merchant. Signs a notification to recheck a payment,
 * never proof of approval. No production registration, provider protocol or payment mutation.
 */
final class SyntheticPaymentCallbackVerifier {
    enum Result { FIRST_SEEN, DUPLICATE, REJECTED, BUSY }

    private static final int WINDOW_SECONDS = 300;
    static final int MAX_EVENTS = 1024;

    interface Receipts {
        Result reserve(long merchant, UUID event, long issuedAt, long cutoff, byte[] payloadHash);
    }

    private final long merchantId;
    private final Clock clock;
    private final SecretKeySpec key;
    private final Receipts receipts;

    SyntheticPaymentCallbackVerifier(long merchantId, Clock clock, byte[] secret, Receipts receipts) {
        if (receipts == null || merchantId <= 0 || clock == null || secret == null || secret.length < 32) {
            throw new IllegalArgumentException("Invalid synthetic callback configuration");
        }
        this.merchantId = merchantId;
        this.clock = clock;
        this.receipts = receipts;
        this.key = new SecretKeySpec(secret, "HmacSHA256");
    }

    // Reconstruct from the trusted local payment rather than consuming callback-supplied fields.
    Result verify(Candidate expected, UUID event, long issuedAt, byte[] signature) {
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
        // Do not retain the signature itself. The canonical payload is independent of key rotation.
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8));
            return receipts.reserve(merchantId, event, issuedAt, now - WINDOW_SECONDS, hash);
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("Synthetic receipt digest unavailable", unavailable);
        }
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
}
