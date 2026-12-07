package io.github.gseobi.commerce.orchestration.admin.service;

import io.github.gseobi.commerce.orchestration.admin.api.TenantSettlementDeadLetterApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantAccessApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementDeadLetterQuery;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementDeadLetterQuery.DeadLetter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class TenantSettlementDeadLetterService implements TenantSettlementDeadLetterApplication {

    private final MerchantAccessApplication access;
    private final TenantSettlementDeadLetterQuery deadLetters;

    @Override
    public List<DeadLetter> list(long merchantId, String trustedActorId, long afterOutboxId) {
        var authorized = access.authorize(merchantId, trustedActorId, MerchantPermission.READ);
        if (afterOutboxId < 0) {
            throw new IllegalArgumentException("Outbox cursor must be non-negative");
        }
        return deadLetters.findAfter(authorized.merchantId(), afterOutboxId);
    }
}
