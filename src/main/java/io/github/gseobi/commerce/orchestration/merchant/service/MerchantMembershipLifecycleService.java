package io.github.gseobi.commerce.orchestration.merchant.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipInvitations;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipLifecycle;
import io.github.gseobi.commerce.orchestration.merchant.entity.MerchantMembership;
import io.github.gseobi.commerce.orchestration.merchant.entity.MembershipRole;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantMembershipRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Optional;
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
class MerchantMembershipLifecycleService implements MerchantMembershipLifecycle, MerchantMembershipInvitations {

    private static final Pattern CANONICAL_ACTOR_ID = Pattern.compile("oidc:[0-9a-f]{64}");

    private static final Pattern INVITATION_TOKEN = Pattern.compile("[a-zA-Z0-9_-]{43}");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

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

    @Override
    public Optional<IssuedInvitation> issue(long merchantId, String requestedBy, String targetActorId, Role role) {
        validateScope(merchantId, requestedBy, targetActorId);
        if (!lockActiveMerchant(merchantId) || !isActiveOperator(merchantId, requestedBy)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        if (role == null || memberships.existsByMerchantIdAndActorId(merchantId, targetActorId)) {
            return Optional.empty();
        }

        byte[] random = new byte[32];
        SECURE_RANDOM.nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        return jdbc.sql("""
                insert into merchant_membership_invitations
                    (merchant_id, issued_by, target_actor_id, target_role, token_digest)
                select :merchantId, :issuedBy, :actorId, :role, :digest
                where not exists (
                    select 1 from merchant_membership_invitations invitation
                    join merchant_memberships issuer on issuer.merchant_id = invitation.merchant_id
                        and issuer.actor_id = invitation.issued_by
                    where invitation.merchant_id = :merchantId and invitation.target_actor_id = :actorId
                        and invitation.accepted_at is null and invitation.cancelled_at is null
                        and invitation.expires_at > statement_timestamp()
                        and issuer.active and issuer.role = 'OPERATOR'
                )
                returning id, expires_at
                """)
                .param("merchantId", merchantId)
                .param("issuedBy", requestedBy)
                .param("actorId", targetActorId)
                .param("role", role.name())
                .param("digest", invitationDigest(token))
                .query((row, index) -> new IssuedInvitation(row.getLong("id"), token,
                        row.getObject("expires_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    @Override
    public boolean accept(long merchantId, String verifiedActorId, String token) {
        validateScope(merchantId, verifiedActorId, verifiedActorId);
        if (token == null || !INVITATION_TOKEN.matcher(token).matches() || !lockActiveMerchant(merchantId)
                || memberships.existsByMerchantIdAndActorId(merchantId, verifiedActorId)) {
            return false;
        }

        var accepted = jdbc.sql("""
                update merchant_membership_invitations invitation
                set accepted_at = statement_timestamp()
                from merchant_memberships issuer
                where invitation.merchant_id = :merchantId and invitation.target_actor_id = :actorId
                    and invitation.token_digest = :digest
                    and invitation.accepted_at is null and invitation.cancelled_at is null
                    and invitation.expires_at > statement_timestamp()
                    and issuer.merchant_id = invitation.merchant_id and issuer.actor_id = invitation.issued_by
                    and issuer.active and issuer.role = 'OPERATOR'
                returning invitation.issued_by, invitation.target_role
                """)
                .param("merchantId", merchantId)
                .param("actorId", verifiedActorId)
                .param("digest", invitationDigest(token))
                .query((row, index) -> new AcceptedInvitation(
                        row.getString("issued_by"), MembershipRole.valueOf(row.getString("target_role"))))
                .optional();
        if (accepted.isEmpty()) {
            return false;
        }

        AcceptedInvitation invitation = accepted.get();
        MerchantMembership membership = memberships.saveAndFlush(
                new MerchantMembership(merchantId, verifiedActorId, invitation.role()));
        recordAudit(membership, invitation.issuedBy(), "INVITATION_ACCEPTED");
        return true;
    }

    @Override
    public boolean cancel(long merchantId, String requestedBy, long invitationId) {
        validateScope(merchantId, requestedBy, requestedBy);
        if (!lockActiveMerchant(merchantId) || !isActiveOperator(merchantId, requestedBy)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }

        return jdbc.sql("""
                update merchant_membership_invitations
                set cancelled_at = statement_timestamp(), cancelled_by = :requestedBy
                where merchant_id = :merchantId and id = :invitationId
                    and accepted_at is null and cancelled_at is null and expires_at > statement_timestamp()
                """)
                .param("merchantId", merchantId)
                .param("invitationId", invitationId)
                .param("requestedBy", requestedBy)
                .update() == 1;
    }

    private static byte[] invitationDigest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private record AcceptedInvitation(String issuedBy, MembershipRole role) {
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
