package io.github.gseobi.commerce.orchestration.merchant.api;

import java.util.Optional;
import java.util.UUID;

/**
 * Internal metadata boundary. Callers supply a merchant scope established by the trusted workflow.
 * The UUID is an opaque reference, not a credential value or a secret-store path.
 */
public interface ProviderCredentialReferences {

    /** Reserves or returns the same pending reference for an active merchant. */
    Optional<UUID> registerPending(ProviderCredentialScope scope);

    /** Trusted callers confirm the provider binding before they activate its reference. */
    boolean activate(ProviderCredentialScope scope, UUID reference);

    /** Stops future lookups, including during a merchant suspension. */
    boolean disable(ProviderCredentialScope scope, UUID reference);

    /** Resolves the active reference for this exact scope and an active merchant. */
    Optional<UUID> findActive(ProviderCredentialScope scope);
}
