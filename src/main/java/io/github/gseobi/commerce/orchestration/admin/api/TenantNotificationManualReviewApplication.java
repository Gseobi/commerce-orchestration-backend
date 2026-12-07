package io.github.gseobi.commerce.orchestration.admin.api;

import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationManualReviewQuery.Page;

public interface TenantNotificationManualReviewApplication {

    /** Reads after the supplied notification ID, or from zero. The actor must come from a trusted boundary. */
    Page list(long merchantId, String trustedActorId, long afterNotificationId);
}
