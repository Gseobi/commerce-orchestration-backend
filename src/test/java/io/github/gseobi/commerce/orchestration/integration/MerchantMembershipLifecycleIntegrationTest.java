package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantAccessApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipLifecycle;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.entity.MerchantMembership;
import io.github.gseobi.commerce.orchestration.merchant.entity.MembershipRole;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantMembershipRepository;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantRepository;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
class MerchantMembershipLifecycleIntegrationTest extends TestcontainersIntegrationSupport {

    private static final String PROVISIONER = actor('a');
    private static final String FIRST = actor('b');
    private static final String SECOND = actor('c');
    private static final String VIEWER = actor('d');

    @Autowired
    private MerchantMembershipLifecycle lifecycle;

    @Autowired
    private MerchantAccessApplication access;

    @Autowired
    private MerchantApplication merchants;

    @Autowired
    private MerchantMembershipRepository memberships;

    @Autowired
    private MerchantRepository merchantRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void concurrentBootstrapGrantsAndAuditsOneInitialOperator() throws Exception {
        long merchantId = register("FIRST");

        assertThat(race(() -> lifecycle.bootstrapOperator(merchantId, PROVISIONER, FIRST),
                () -> lifecycle.bootstrapOperator(merchantId, PROVISIONER, SECOND)))
                .containsExactlyInAnyOrder(true, false);
        assertThat(activeOperators(merchantId)).isOne();
        var audit = audits(merchantId);
        assertThat(audit).hasSize(1);
        AuditEntry granted = audit.getFirst();
        assertThat(granted.action()).isEqualTo("OPERATOR_BOOTSTRAPPED");
        assertThat(granted.requestedBy()).isEqualTo(PROVISIONER);
        assertThat(granted.targetActorId()).isIn(FIRST, SECOND);
        assertThat(granted.targetRole()).isEqualTo("OPERATOR");
        assertThat(access.authorize(merchantId, granted.targetActorId(), MerchantPermission.WRITE)
                .merchantId()).isEqualTo(merchantId);
        assertThat(lifecycle.bootstrapOperator(merchantId, PROVISIONER, granted.targetActorId())).isFalse();
        assertThat(audits(merchantId)).containsExactly(granted);
    }

    @Test
    void bootstrapRejectsInvalidOrInactiveScopeAndDoesNotReplaceExistingMembership() {
        long merchantId = register("FIRST");
        addMembership(merchantId, VIEWER, MembershipRole.VIEWER);

        assertForbidden(() -> lifecycle.bootstrapOperator(merchantId, "unverified", FIRST));
        assertForbidden(() -> lifecycle.bootstrapOperator(0, PROVISIONER, FIRST));
        assertThat(lifecycle.bootstrapOperator(merchantId, PROVISIONER, VIEWER)).isFalse();
        assertThat(lifecycle.bootstrapOperator(Long.MAX_VALUE, PROVISIONER, FIRST)).isFalse();
        assertThat(audits(merchantId)).isEmpty();

        var merchant = merchantRepository.findById(merchantId).orElseThrow();
        merchant.suspend();
        merchantRepository.saveAndFlush(merchant);
        assertThat(lifecycle.bootstrapOperator(merchantId, PROVISIONER, FIRST)).isFalse();
    }

    @Test
    void revokeIsTenantScopedAndImmediatelyAffectsNextAuthorization() {
        long merchantId = register("FIRST");
        long otherMerchant = register("SECOND");
        assertThat(lifecycle.bootstrapOperator(merchantId, PROVISIONER, FIRST)).isTrue();
        assertThat(lifecycle.bootstrapOperator(otherMerchant, PROVISIONER, SECOND)).isTrue();
        addMembership(merchantId, VIEWER, MembershipRole.VIEWER);
        addMembership(otherMerchant, VIEWER, MembershipRole.VIEWER);

        assertForbidden(() -> lifecycle.revoke(merchantId, VIEWER, FIRST));
        assertForbidden(() -> lifecycle.revoke(merchantId, SECOND, VIEWER));
        assertThat(lifecycle.revoke(merchantId, FIRST, SECOND)).isFalse();
        assertThat(lifecycle.revoke(merchantId, FIRST, FIRST)).isFalse();
        assertThat(lifecycle.revoke(merchantId, FIRST, VIEWER)).isTrue();
        assertThat(lifecycle.revoke(merchantId, FIRST, VIEWER)).isFalse();

        assertThatThrownBy(() -> access.authorize(merchantId, VIEWER, MerchantPermission.READ))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(access.authorize(otherMerchant, VIEWER, MerchantPermission.READ).merchantId())
                .isEqualTo(otherMerchant);
        assertThat(audits(merchantId)).containsExactly(
                new AuditEntry("OPERATOR_BOOTSTRAPPED", PROVISIONER, FIRST, "OPERATOR"),
                new AuditEntry("MEMBERSHIP_REVOKED", FIRST, VIEWER, "VIEWER"));
    }

    @Test
    void concurrentRevocationsLeaveOneActiveOperatorAndOneRevocationAudit() throws Exception {
        long merchantId = register("FIRST");
        assertThat(lifecycle.bootstrapOperator(merchantId, PROVISIONER, FIRST)).isTrue();
        addMembership(merchantId, SECOND, MembershipRole.OPERATOR);

        assertThat(race(() -> lifecycle.revoke(merchantId, FIRST, FIRST),
                () -> lifecycle.revoke(merchantId, SECOND, SECOND)))
                .containsExactlyInAnyOrder(true, false);

        assertThat(activeOperators(merchantId)).isOne();
        var audits = audits(merchantId);
        assertThat(audits).hasSize(2);
        AuditEntry revoked = audits.getLast();
        assertThat(revoked.action()).isEqualTo("MEMBERSHIP_REVOKED");
        assertThat(revoked.targetActorId()).isEqualTo(revoked.requestedBy());
        assertForbidden(() -> lifecycle.revoke(merchantId, revoked.requestedBy(), FIRST));
    }

    @Test
    void writesToMembershipAndAuditRollBackTogether() {
        long merchantId = register("FIRST");
        jdbc.execute("""
                alter table merchant_membership_audit add constraint ck_test_audit_write_failure
                    check (action = 'UNAVAILABLE') not valid
                """);
        try {
            assertThatThrownBy(() -> lifecycle.bootstrapOperator(merchantId, PROVISIONER, FIRST))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(activeOperators(merchantId)).isZero();
        } finally {
            jdbc.execute("alter table merchant_membership_audit drop constraint ck_test_audit_write_failure");
        }
        assertThat(lifecycle.bootstrapOperator(merchantId, PROVISIONER, FIRST)).isTrue();
        addMembership(merchantId, VIEWER, MembershipRole.VIEWER);

        jdbc.execute("""
                alter table merchant_membership_audit add constraint ck_test_audit_write_failure
                    check (action <> 'MEMBERSHIP_REVOKED')
                """);
        try {
            assertThatThrownBy(() -> lifecycle.revoke(merchantId, FIRST, VIEWER))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("alter table merchant_membership_audit drop constraint ck_test_audit_write_failure");
        }
        assertThat(access.authorize(merchantId, VIEWER, MerchantPermission.READ).merchantId())
                .isEqualTo(merchantId);
        assertThat(audits(merchantId)).containsExactly(
                new AuditEntry("OPERATOR_BOOTSTRAPPED", PROVISIONER, FIRST, "OPERATOR"));
    }

    private static List<Boolean> race(BooleanSupplier first, BooleanSupplier second) throws Exception {
        var start = new CompletableFuture<Void>();
        var firstResult = start.thenApplyAsync(ignored -> first.getAsBoolean());
        var secondResult = start.thenApplyAsync(ignored -> second.getAsBoolean());
        start.complete(null);
        return List.of(firstResult.get(10, TimeUnit.SECONDS), secondResult.get(10, TimeUnit.SECONDS));
    }

    private static void assertForbidden(BooleanSupplier operation) {
        assertThatThrownBy(operation::getAsBoolean).isInstanceOfSatisfying(
                BusinessException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    private List<AuditEntry> audits(long merchantId) {
        return jdbc.query("""
                select action, requested_by, target_actor_id, target_role
                from merchant_membership_audit where merchant_id = ? order by id
                """, (row, index) -> new AuditEntry(row.getString(1), row.getString(2), row.getString(3),
                row.getString(4)), merchantId);
    }

    private long register(String code) {
        return merchants.registerMerchant(new MerchantRegistrationCommand(code, code, "Asia/Seoul")).id();
    }

    private void addMembership(long merchantId, String actorId, MembershipRole role) {
        memberships.saveAndFlush(new MerchantMembership(merchantId, actorId, role));
    }

    private long activeOperators(long merchantId) {
        return memberships.countByMerchantIdAndRoleAndActiveTrue(merchantId, MembershipRole.OPERATOR);
    }

    private static String actor(char digit) {
        return "oidc:" + String.valueOf(digit).repeat(64);
    }

    private record AuditEntry(String action, String requestedBy, String targetActorId, String targetRole) {
    }
}
