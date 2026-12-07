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

    enum Role {
        VIEWER,
        OPERATOR
    }

    record IssuedInvitation(String token, Instant expiresAt) {

        @Override
        public String toString() {
            return "IssuedInvitation[expiresAt=" + expiresAt + "]";
        }
    }
}
