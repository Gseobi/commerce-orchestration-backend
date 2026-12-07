package io.github.gseobi.commerce.orchestration.notification.service;

import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationManualReviewQuery;
import java.time.LocalDateTime;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class TenantNotificationManualReviewView implements TenantNotificationManualReviewQuery {

    private static final int PAGE_SIZE = 100;
    private static final Set<String> FAILURE_CODES = Set.of(
            "DELIVERY_LEASE_EXPIRED",
            "DELIVERY_OUTCOME_UNKNOWN",
            "DELIVERY_RECIPIENT_INACTIVE",
            "DELIVERY_RECIPIENT_MISSING",
            "DELIVERY_REJECTED",
            "DELIVERY_RETRY_EXHAUSTED"
    );

    private final JdbcClient jdbc;

    @Override
    public Page findAfter(long merchantId, long afterNotificationId) {
        var entries = jdbc.sql("""
                select id, order_id, failure_code, created_at, last_attempt_at, updated_at
                from notification_events
                where merchant_id = :merchantId and ownership_mode = 'TENANT'
                  and event_type = 'SETTLEMENT_REQUESTED' and source_settlement_id is not null
                  and status = 'MANUAL_INTERVENTION_REQUIRED' and id > :afterNotificationId
                order by id
                limit :fetchSize
                """)
                .param("merchantId", merchantId)
                .param("afterNotificationId", afterNotificationId)
                .param("fetchSize", PAGE_SIZE + 1)
                .query((rs, row) -> new ManualReview(rs.getLong("id"), rs.getLong("order_id"),
                        safeFailureCode(rs.getString("failure_code")),
                        rs.getObject("created_at", LocalDateTime.class),
                        rs.getObject("last_attempt_at", LocalDateTime.class),
                        rs.getObject("updated_at", LocalDateTime.class)))
                .list();
        if (entries.size() <= PAGE_SIZE) {
            return new Page(entries, null);
        }
        var page = entries.subList(0, PAGE_SIZE);
        return new Page(page, page.getLast().notificationId());
    }

    private String safeFailureCode(String code) {
        return code != null && FAILURE_CODES.contains(code) ? code : "DELIVERY_UNCLASSIFIED";
    }
}
