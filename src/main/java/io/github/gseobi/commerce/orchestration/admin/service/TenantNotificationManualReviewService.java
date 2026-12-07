package io.github.gseobi.commerce.orchestration.admin.service;

import io.github.gseobi.commerce.orchestration.admin.api.TenantNotificationManualReviewApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantAccessApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationManualReviewQuery;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationManualReviewQuery.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class TenantNotificationManualReviewService implements TenantNotificationManualReviewApplication {

    private final MerchantAccessApplication access;
    private final TenantNotificationManualReviewQuery manualReview;

    @Override
    public Page list(long merchantId, String trustedActorId, long afterNotificationId) {
        var authorized = access.authorize(merchantId, trustedActorId, MerchantPermission.READ);
        if (afterNotificationId < 0) {
            throw new IllegalArgumentException("Notification cursor must be non-negative");
        }
        return manualReview.findAfter(authorized.merchantId(), afterNotificationId);
    }
}
