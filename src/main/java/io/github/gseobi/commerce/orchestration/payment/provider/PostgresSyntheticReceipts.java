package io.github.gseobi.commerce.orchestration.payment.provider;

import io.github.gseobi.commerce.orchestration.payment.provider.SyntheticPaymentCallbackVerifier.Result;
import java.security.MessageDigest;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PostgresSyntheticReceipts implements SyntheticPaymentCallbackVerifier.Receipts {
    private final JdbcTemplate jdbc;

    PostgresSyntheticReceipts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Result reserve(long merchant, UUID event, long issuedAt, long cutoff, byte[] hash) {
        // Serialise the per-merchant window limit across replicas. The PK protects every event.
        jdbc.queryForObject("select pg_advisory_xact_lock(?)", (row, i) -> true, merchant);
        var previous = jdbc.query("""
                select payload_hash from synthetic_callback_receipts where merchant_id = ? and event_id = ?
                """, (row, i) -> row.getBytes(1), merchant, event);
        if (!previous.isEmpty()) {
            return MessageDigest.isEqual(previous.getFirst(), hash) ? Result.DUPLICATE : Result.REJECTED;
        }
        long active = jdbc.queryForObject("""
                select count(*) from synthetic_callback_receipts where merchant_id = ? and issued_at >= ?
                """, Long.class, merchant, cutoff);
        if (active >= SyntheticPaymentCallbackVerifier.MAX_EVENTS) {
            return Result.BUSY;
        }
        jdbc.update("""
                insert into synthetic_callback_receipts (merchant_id, event_id, payload_hash, issued_at)
                values (?, ?, ?, ?)
                """, merchant, event, hash, issuedAt);
        return Result.FIRST_SEEN;
    }
}
