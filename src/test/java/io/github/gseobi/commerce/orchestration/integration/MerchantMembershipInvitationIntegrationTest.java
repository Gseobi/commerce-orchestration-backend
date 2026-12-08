package io.github.gseobi.commerce.orchestration.integration;

import static io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipInvitations.Role.OPERATOR;
import static io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipInvitations.Role.VIEWER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantAccessApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipInvitations;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipLifecycle;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantRepository;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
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
class MerchantMembershipInvitationIntegrationTest extends TestcontainersIntegrationSupport {

    private static final String ISSUER = actor('a');
    private static final String TARGET = actor('b');
    private static final String OTHER = actor('c');

    @Autowired private MerchantMembershipInvitations invitations;
    @Autowired private MerchantMembershipLifecycle lifecycle;
    @Autowired private MerchantAccessApplication access;
    @Autowired private MerchantApplication merchants;
    @Autowired private MerchantRepository merchantRepository;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void scopeAndActorBindAcceptanceAndConcurrentReplayMutatesOnce() throws Exception {
        long merchant = register("FIRST");
        long foreignMerchant = register("SECOND");
        var issued = invitations.issue(merchant, ISSUER, TARGET, VIEWER).orElseThrow();

        assertThat(issued.toString()).doesNotContain(issued.token());
        assertThat(jdbc.queryForObject("""
                select octet_length(token_digest) from merchant_membership_invitations where merchant_id = ?
                """, Integer.class, merchant)).isEqualTo(32);
        assertThat(invitations.issue(merchant, ISSUER, TARGET, OPERATOR)).isEmpty();
        assertThat(invitations.accept(merchant, OTHER, issued.token())).isFalse();
        assertThat(invitations.accept(foreignMerchant, TARGET, issued.token())).isFalse();
        assertThat(invitations.accept(merchant, TARGET, "invalid")).isFalse();

        var start = new CompletableFuture<Void>();
        var first = start.thenApplyAsync(ignored -> invitations.accept(merchant, TARGET, issued.token()));
        var second = start.thenApplyAsync(ignored -> invitations.accept(merchant, TARGET, issued.token()));
        start.complete(null);
        assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(true, false);

        assertThat(access.authorize(merchant, TARGET, MerchantPermission.READ).merchantId()).isEqualTo(merchant);
        assertThatThrownBy(() -> access.authorize(merchant, TARGET, MerchantPermission.WRITE))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(invitationAudits(merchant)).isOne();
        assertThat(invitationAudits(foreignMerchant)).isZero();
        assertThat(invitations.issue(merchant, ISSUER, TARGET, OPERATOR)).isEmpty();
        assertThat(lifecycle.revoke(merchant, ISSUER, TARGET)).isTrue();
        assertThat(invitations.issue(merchant, ISSUER, TARGET, OPERATOR)).isEmpty();
        assertThat(invitations.accept(merchant, TARGET, issued.token())).isFalse();
        assertThat(invitationAudits(merchant)).isOne();
    }

    @Test
    void expiringAnInvitationAllowsNewIssueWithoutRestoringTheOldToken() {
        long merchant = register("FIRST");
        var first = invitations.issue(merchant, ISSUER, TARGET, VIEWER).orElseThrow();
        jdbc.update("""
                update merchant_membership_invitations
                set created_at = statement_timestamp() - interval '2 days',
                    expires_at = statement_timestamp() - interval '1 day'
                where merchant_id = ?
                """, merchant);

        var next = invitations.issue(merchant, ISSUER, TARGET, OPERATOR).orElseThrow();
        assertThat(invitations.accept(merchant, TARGET, first.token())).isFalse();
        assertThat(invitations.accept(merchant, TARGET, next.token())).isTrue();
        assertThat(access.authorize(merchant, TARGET, MerchantPermission.WRITE).merchantId()).isEqualTo(merchant);
        assertThat(invitationAudits(merchant)).isOne();
    }

    @Test
    void viewerRevokedIssuerAndSuspendedMerchantCannotIssueOrSupportAcceptance() {
        long merchant = register("FIRST");
        var viewer = invitations.issue(merchant, ISSUER, OTHER, VIEWER).orElseThrow();
        assertThat(invitations.accept(merchant, OTHER, viewer.token())).isTrue();
        assertThatThrownBy(() -> invitations.issue(merchant, OTHER, TARGET, OPERATOR))
                .isInstanceOf(BusinessException.class);

        String nextIssuer = actor('d');
        var operator = invitations.issue(merchant, ISSUER, nextIssuer, OPERATOR).orElseThrow();
        assertThat(invitations.accept(merchant, nextIssuer, operator.token())).isTrue();
        var old = invitations.issue(merchant, ISSUER, TARGET, OPERATOR).orElseThrow();
        assertThat(lifecycle.revoke(merchant, nextIssuer, ISSUER)).isTrue();
        assertThat(invitations.accept(merchant, TARGET, old.token())).isFalse();

        var pending = invitations.issue(merchant, nextIssuer, TARGET, OPERATOR).orElseThrow();
        var entity = merchantRepository.findById(merchant).orElseThrow();
        entity.suspend();
        merchantRepository.saveAndFlush(entity);
        assertThat(invitations.accept(merchant, TARGET, pending.token())).isFalse();
        assertThatThrownBy(() -> invitations.issue(merchant, nextIssuer, TARGET, OPERATOR))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void auditFailureRollsBackConsumptionAndMembershipCreation() {
        long merchant = register("FIRST");
        var issued = invitations.issue(merchant, ISSUER, TARGET, VIEWER).orElseThrow();
        jdbc.execute("""
                alter table merchant_membership_audit add constraint ck_test_invitation_audit_failure
                    check (action <> 'INVITATION_ACCEPTED')
                """);
        try {
            assertThatThrownBy(() -> invitations.accept(merchant, TARGET, issued.token()))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("alter table merchant_membership_audit drop constraint ck_test_invitation_audit_failure");
        }

        assertThat(invitationAudits(merchant)).isZero();
        assertThatThrownBy(() -> access.authorize(merchant, TARGET, MerchantPermission.READ))
                .isInstanceOf(BusinessException.class);
        assertThat(invitations.accept(merchant, TARGET, issued.token())).isTrue();
        assertThat(invitationAudits(merchant)).isOne();
    }

    @Test
    void cancellationIsScopedAuditedAndAllowsReplacementWithoutReusingTheOldToken() {
        long merchant = register("FIRST");
        long otherMerchant = register("SECOND");
        var viewer = invitations.issue(merchant, ISSUER, OTHER, VIEWER).orElseThrow();
        assertThat(invitations.accept(merchant, OTHER, viewer.token())).isTrue();
        var issued = invitations.issue(merchant, ISSUER, TARGET, VIEWER).orElseThrow();

        assertThatThrownBy(() -> invitations.cancel(merchant, OTHER, issued.invitationId()))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(invitations.cancel(otherMerchant, ISSUER, issued.invitationId())).isFalse();
        assertThat(invitations.cancel(merchant, ISSUER, viewer.invitationId())).isFalse();
        assertThat(invitations.cancel(merchant, ISSUER, issued.invitationId())).isTrue();
        assertThat(invitations.cancel(merchant, ISSUER, issued.invitationId())).isFalse();
        assertThat(invitations.accept(merchant, TARGET, issued.token())).isFalse();
        assertThat(jdbc.queryForObject("""
                select cancelled_by from merchant_membership_invitations
                where id = ? and merchant_id = ? and cancelled_at is not null and accepted_at is null
                """, String.class, issued.invitationId(), merchant)).isEqualTo(ISSUER);

        var replacement = invitations.issue(merchant, ISSUER, TARGET, OPERATOR).orElseThrow();
        assertThat(replacement.invitationId()).isNotEqualTo(issued.invitationId());
        assertThat(invitations.cancel(merchant, ISSUER, issued.invitationId())).isFalse();
        assertThat(invitations.accept(merchant, TARGET, replacement.token())).isTrue();
    }

    @Test
    void expiredInvitationCannotBeCancelled() {
        long merchant = register("FIRST");
        var issued = invitations.issue(merchant, ISSUER, TARGET, VIEWER).orElseThrow();
        jdbc.update("""
                update merchant_membership_invitations
                set created_at = statement_timestamp() - interval '2 days',
                    expires_at = statement_timestamp() - interval '1 day'
                where id = ?
                """, issued.invitationId());

        assertThat(invitations.cancel(merchant, ISSUER, issued.invitationId())).isFalse();
        assertThat(jdbc.queryForObject("""
                select cancelled_at is null from merchant_membership_invitations where id = ?
                """, Boolean.class, issued.invitationId())).isTrue();
    }

    @Test
    void concurrentAcceptanceAndCancellationProduceOnlyOneTerminalState() throws Exception {
        long merchant = register("FIRST");
        var issued = invitations.issue(merchant, ISSUER, TARGET, VIEWER).orElseThrow();

        var start = new CompletableFuture<Void>();
        var accepted = start.thenApplyAsync(ignored -> invitations.accept(merchant, TARGET, issued.token()));
        var cancelled = start.thenApplyAsync(ignored -> invitations.cancel(merchant, ISSUER, issued.invitationId()));
        start.complete(null);
        boolean acceptedResult = accepted.get(10, TimeUnit.SECONDS);
        boolean cancelledResult = cancelled.get(10, TimeUnit.SECONDS);

        assertThat(List.of(acceptedResult, cancelledResult)).containsExactlyInAnyOrder(true, false);
        assertThat(invitationAudits(merchant)).isEqualTo(acceptedResult ? 1L : 0L);
        assertThat(jdbc.queryForObject("""
                select cancelled_at is not null and accepted_at is null
                from merchant_membership_invitations where id = ?
                """, Boolean.class, issued.invitationId())).isEqualTo(cancelledResult);
        assertThat(invitations.accept(merchant, TARGET, issued.token())).isFalse();
        assertThat(invitations.cancel(merchant, ISSUER, issued.invitationId())).isFalse();
    }

    private long invitationAudits(long merchant) {
        return jdbc.queryForObject("""
                select count(*) from merchant_membership_audit
                where merchant_id = ? and action = 'INVITATION_ACCEPTED'
                """, Long.class, merchant);
    }

    private long register(String code) {
        long merchant = merchants.registerMerchant(new MerchantRegistrationCommand(code, code, "Asia/Seoul")).id();
        assertThat(lifecycle.bootstrapOperator(merchant, ISSUER, ISSUER)).isTrue();
        return merchant;
    }

    private static String actor(char digit) {
        return "oidc:" + String.valueOf(digit).repeat(64);
    }
}
