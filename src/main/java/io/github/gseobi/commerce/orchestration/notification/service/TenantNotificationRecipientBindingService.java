package io.github.gseobi.commerce.orchestration.notification.service;

import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationRecipientBindings;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class TenantNotificationRecipientBindingService implements TenantNotificationRecipientBindings {

    private final JdbcClient jdbc;

    @Override
    public boolean bind(long merchantId, UUID recipientReference) {
        return jdbc.sql("""
                insert into tenant_notification_recipient_bindings (merchant_id, recipient_reference)
                values (:merchantId, :recipientReference)
                on conflict do nothing
                """)
                .param("merchantId", merchantId)
                .param("recipientReference", Objects.requireNonNull(recipientReference))
                .update() == 1;
    }

    @Override
    public boolean revoke(long merchantId, UUID recipientReference) {
        return jdbc.sql("""
                update tenant_notification_recipient_bindings
                set revoked_at = clock_timestamp()
                where merchant_id = :merchantId and recipient_reference = :recipientReference
                  and revoked_at is null
                """)
                .param("merchantId", merchantId)
                .param("recipientReference", Objects.requireNonNull(recipientReference))
                .update() == 1;
    }

    @Override
    public Optional<UUID> findActiveReference(long merchantId) {
        return jdbc.sql("""
                select recipient_reference from tenant_notification_recipient_bindings
                where merchant_id = :merchantId and revoked_at is null
                """)
                .param("merchantId", merchantId)
                .query((rs, row) -> rs.getObject("recipient_reference", UUID.class))
                .optional();
    }

    @Override
    public boolean isActive(long merchantId, UUID recipientReference) {
        return findActiveReference(merchantId).filter(Objects.requireNonNull(recipientReference)::equals).isPresent();
    }
}
