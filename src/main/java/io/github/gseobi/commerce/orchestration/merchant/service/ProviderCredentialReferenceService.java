package io.github.gseobi.commerce.orchestration.merchant.service;

import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialReferences;
import io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialScope;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class ProviderCredentialReferenceService implements ProviderCredentialReferences {

    private final JdbcClient jdbc;

    @Override
    @Transactional
    public Optional<UUID> registerPending(ProviderCredentialScope scope) {
        return scoped("""
                with active_merchant as (
                    select id from merchants
                    where id = :merchantId and status = 'ACTIVE'
                    for share
                )
                insert into merchant_provider_credential_references as c
                    (reference, merchant_id, provider_code, environment)
                select :reference, id, :provider, :environment
                from active_merchant
                on conflict (merchant_id, provider_code, environment) do update
                set reference = c.reference
                where c.status = 'PENDING'
                returning reference
                """, scope)
                .param("reference", UUID.randomUUID())
                .query((row, index) -> row.getObject("reference", UUID.class))
                .optional();
    }

    @Override
    @Transactional
    public boolean activate(ProviderCredentialScope scope, UUID reference) {
        return scoped("""
                with active_merchant as (
                    select id from merchants
                    where id = :merchantId and status = 'ACTIVE'
                    for share
                )
                update merchant_provider_credential_references c
                set status = 'ACTIVE', updated_at = current_timestamp
                from active_merchant m
                where c.merchant_id = m.id and c.provider_code = :provider and c.environment = :environment
                    and c.reference = :reference and c.status = 'PENDING'
                """, scope)
                .param("reference", Objects.requireNonNull(reference))
                .update() == 1;
    }

    @Override
    @Transactional
    public boolean disable(ProviderCredentialScope scope, UUID reference) {
        return scoped("""
                update merchant_provider_credential_references
                set status = 'DISABLED', updated_at = current_timestamp
                where merchant_id = :merchantId and provider_code = :provider and environment = :environment
                    and reference = :reference and status in ('PENDING', 'ACTIVE')
                """, scope)
                .param("reference", Objects.requireNonNull(reference))
                .update() == 1;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findActive(ProviderCredentialScope scope) {
        return scoped("""
                select c.reference
                from merchant_provider_credential_references c
                join merchants m on m.id = c.merchant_id
                where c.merchant_id = :merchantId and c.provider_code = :provider and c.environment = :environment
                    and c.status = 'ACTIVE' and m.status = 'ACTIVE'
                """, scope)
                .query((row, index) -> row.getObject("reference", UUID.class))
                .optional();
    }

    private JdbcClient.StatementSpec scoped(String statement, ProviderCredentialScope scope) {
        return jdbc.sql(statement)
                .param("merchantId", scope.merchantId())
                .param("provider", scope.provider())
                .param("environment", scope.environment().name());
    }
}
