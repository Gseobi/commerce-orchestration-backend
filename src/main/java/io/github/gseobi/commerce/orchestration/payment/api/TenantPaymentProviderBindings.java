package io.github.gseobi.commerce.orchestration.payment.api;

import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialScope;
import java.util.UUID;

/** Internal capability and credential metadata lookup for an already-authorized merchant scope. */
public interface TenantPaymentProviderBindings {

    Resolution resolve(ProviderCredentialScope scope, Operation operation);

    enum Operation {
        APPROVE,
        CANCEL,
        CONFIRM,
        VERIFY_CALLBACK
    }

    sealed interface Resolution permits Resolved, Unavailable {
    }

    record Resolved(ProviderCredentialScope scope, Operation operation, UUID credentialReference) implements Resolution {

        @Override
        public String toString() {
            return "Resolved[operation=" + operation + "]";
        }
    }

    enum Unavailable implements Resolution {
        PROVIDER_NOT_REGISTERED,
        OPERATION_NOT_SUPPORTED,
        ACTIVE_BINDING_NOT_FOUND
    }
}
