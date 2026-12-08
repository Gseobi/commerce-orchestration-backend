package io.github.gseobi.commerce.orchestration.merchant.api;

import java.time.Instant;
import java.util.Optional;

/**
 * Internal invitation boundary for server-verified identities and trusted provisioning.
 * Only the issuing caller receives a raw token for secure delivery to the intended actor.
 */
public interface MerchantMembershipInvitations {

    Optional<IssuedInvitation> issue(long merchantId, String requestedBy, String targetActorId, Role role);

    boolean accept(long merchantId, String verifiedActorId, String token);

    /** Cancels one outstanding invitation by its internal ID without the original token. */
    boolean cancel(long merchantId, String requestedBy, long invitationId);

    enum Role {
        VIEWER,
        OPERATOR
    }

    record IssuedInvitation(long invitationId, String token, Instant expiresAt) {

        @Override
        public String toString() {
            return "IssuedInvitation[invitationId=" + invitationId + ", expiresAt=" + expiresAt + "]";
        }
    }
}
