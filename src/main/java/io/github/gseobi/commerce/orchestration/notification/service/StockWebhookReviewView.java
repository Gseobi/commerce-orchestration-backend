package io.github.gseobi.commerce.orchestration.notification.service;

import io.github.gseobi.commerce.orchestration.notification.api.StockWebhookReviews;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class StockWebhookReviewView implements StockWebhookReviews {
    private final JdbcTemplate jdbc;

    @Override
    public List<Entry> findAfter(long merchantId, long afterMovementId) {
        return jdbc.query("""
                select i.movement_id, i.status, i.attempts, i.failure_code
                from stock_shortage_notification_inbox i
                join inventory_shortage_events e using (movement_id)
                where e.merchant_id = ? and i.status = 'REVIEW' and i.movement_id > ?
                order by i.movement_id limit 100
                """, (rs, row) -> new Entry(rs.getLong("movement_id"), rs.getString("status"),
                        rs.getInt("attempts"), safeCode(rs.getString("failure_code"))), merchantId, afterMovementId);
    }

    private static String safeCode(String code) {
        return code != null && code.matches("LEASE_EXPIRED|OUTCOME_UNKNOWN|HTTP_[1-5][0-9]{2}") ? code : "UNKNOWN";
    }
}
