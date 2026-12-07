package io.github.gseobi.commerce.orchestration.merchant.api;

/**
 * Internal management boundary. Callers supply server-verified actor IDs and a scope approved
 * by a trusted provisioning workflow. Merchant business permissions alone do not grant access.
 */
public interface MerchantMembershipLifecycle {

    /** Grants the first operator membership once for an active merchant. */
    boolean bootstrapOperator(long merchantId, String requestedBy, String targetActorId);

    /** Revokes an active membership, preserving at least one active operator. */
    boolean revoke(long merchantId, String requestedBy, String targetActorId);
}
