package io.github.gseobi.commerce.orchestration.notification.api;

import java.util.Optional;
import java.util.UUID;

/** Internal settlement notification configuration. Callers supply an already-authorized merchant scope. */
public interface TenantNotificationRecipientBindings {

    /** Binds a fresh opaque reference if the merchant has no active binding. */
    boolean bind(long merchantId, UUID recipientReference);

    /** Revokes the exact active reference for this merchant. Revocation is permanent for that reference. */
    boolean revoke(long merchantId, UUID recipientReference);

    /** Finds the merchant's configured reference for an initial delivery. */
    Optional<UUID> findActiveReference(long merchantId);

    /** Checks an already selected reference without falling back to a replacement. */
    boolean isActive(long merchantId, UUID recipientReference);
}
