package io.github.gseobi.commerce.orchestration.notification.api;

import java.time.LocalDateTime;
import java.util.List;

public interface TenantNotificationManualReviewQuery {

    /** Lists up to 100 settlement notifications awaiting manual review for the authorized merchant scope. */
    Page findAfter(long merchantId, long afterNotificationId);

    record ManualReview(long notificationId, long orderId, String failureCode,
            LocalDateTime createdAt, LocalDateTime lastAttemptAt, LocalDateTime updatedAt) {
    }

    /** The next cursor is null when this read found no additional row in the same scope. */
    record Page(List<ManualReview> entries, Long nextAfterNotificationId) {

        public Page {
            entries = List.copyOf(entries);
        }
    }
}
