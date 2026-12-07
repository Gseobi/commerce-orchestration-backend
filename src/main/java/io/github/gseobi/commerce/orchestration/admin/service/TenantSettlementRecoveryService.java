package io.github.gseobi.commerce.orchestration.admin.service;

import io.github.gseobi.commerce.orchestration.admin.api.TenantSettlementRecoveryApplication;
import io.github.gseobi.commerce.orchestration.audit.api.TenantOrderAuditRecorder;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantAccessApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementRecovery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class TenantSettlementRecoveryService implements TenantSettlementRecoveryApplication {

    private final MerchantAccessApplication access;
    private final TenantSettlementRecovery recovery;
    private final TenantOrderAuditRecorder audit;

    @Override
    @Transactional
    public boolean requeue(long merchantId, String trustedActorId, long outboxId, long expectedVersion) {
        var authorized = access.authorize(merchantId, trustedActorId, MerchantPermission.WRITE);
        var orderId = recovery.requeueAndGetOrderId(authorized.merchantId(), outboxId, expectedVersion);
        if (orderId.isEmpty()) {
            return false;
        }
        audit.recordSettlementRequeued(authorized.merchantId(), orderId.getAsLong(), outboxId,
                expectedVersion, authorized.actorId());
        return true;
    }
}
