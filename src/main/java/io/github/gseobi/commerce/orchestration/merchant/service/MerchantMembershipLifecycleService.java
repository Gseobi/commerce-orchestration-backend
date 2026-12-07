package io.github.gseobi.commerce.orchestration.merchant.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipLifecycle;
import io.github.gseobi.commerce.orchestration.merchant.entity.MerchantMembership;
import io.github.gseobi.commerce.orchestration.merchant.entity.MembershipRole;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantMembershipRepository;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
class MerchantMembershipLifecycleService implements MerchantMembershipLifecycle {

    private static final Pattern CANONICAL_ACTOR_ID = Pattern.compile("oidc:[0-9a-f]{64}");

    private final MerchantMembershipRepository memberships;
    private final JdbcClient jdbc;

    @Override
    public boolean bootstrapOperator(long merchantId, String requestedBy, String targetActorId) {
        validateScope(merchantId, requestedBy, targetActorId);
        if (!lockActiveMerchant(merchantId)
                || memberships.existsByMerchantIdAndRole(merchantId, MembershipRole.OPERATOR)
                || memberships.existsByMerchantIdAndActorId(merchantId, targetActorId)) {
            return false;
        }

        MerchantMembership membership = memberships.saveAndFlush(
                new MerchantMembership(merchantId, targetActorId, MembershipRole.OPERATOR));
        recordAudit(membership, requestedBy, "OPERATOR_BOOTSTRAPPED");
        return true;
    }

    @Override
    public boolean revoke(long merchantId, String requestedBy, String targetActorId) {
        validateScope(merchantId, requestedBy, targetActorId);
        if (!lockActiveMerchant(merchantId) || !isActiveOperator(merchantId, requestedBy)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }

        var target = memberships.findByMerchantIdAndActorIdAndActiveTrue(merchantId, targetActorId);
        if (target.isEmpty()) {
            return false;
        }

        MerchantMembership membership = target.get();
        if (membership.getRole() == MembershipRole.OPERATOR
                && memberships.countByMerchantIdAndRoleAndActiveTrue(merchantId, MembershipRole.OPERATOR) <= 1) {
            return false;
        }

        membership.revoke();
        memberships.flush();
        recordAudit(membership, requestedBy, "MEMBERSHIP_REVOKED");
        return true;
    }

    private boolean lockActiveMerchant(long merchantId) {
        return jdbc.sql("""
                select id from merchants
                where id = :merchantId and status = 'ACTIVE'
                for update
                """)
                .param("merchantId", merchantId)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    private boolean isActiveOperator(long merchantId, String actorId) {
        return memberships.findByMerchantIdAndActorIdAndActiveTrue(merchantId, actorId)
                .filter(membership -> membership.getRole() == MembershipRole.OPERATOR)
                .isPresent();
    }

    private void recordAudit(MerchantMembership membership, String requestedBy, String action) {
        jdbc.sql("""
                insert into merchant_membership_audit
                    (merchant_id, requested_by, target_actor_id, target_role, action)
                values (:merchantId, :requestedBy, :targetActorId, :targetRole, :action)
                """)
                .param("merchantId", membership.getMerchantId())
                .param("requestedBy", requestedBy)
                .param("targetActorId", membership.getActorId())
                .param("targetRole", membership.getRole().name())
                .param("action", action)
                .update();
    }

    private static void validateScope(long merchantId, String requestedBy, String targetActorId) {
        if (merchantId <= 0 || !isCanonicalActor(requestedBy) || !isCanonicalActor(targetActorId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }

    private static boolean isCanonicalActor(String actorId) {
        return actorId != null && CANONICAL_ACTOR_ID.matcher(actorId).matches();
    }
}
