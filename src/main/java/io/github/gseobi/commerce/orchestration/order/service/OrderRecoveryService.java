package io.github.gseobi.commerce.orchestration.order.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantAccessApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.merchant.api.RecoveryDecision;
import io.github.gseobi.commerce.orchestration.order.api.OrderRecovery;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
class OrderRecoveryService implements OrderRecovery {
    private final JdbcTemplate jdbc;
    private final MerchantAccessApplication access;

    @Override
    public java.util.Optional<Policy> current(long merchantId, String trustedActor) {
        access.authorize(merchantId, trustedActor, MerchantPermission.READ);
        return jdbc.query("""
                select version, max_retries from tenant_recovery_policies
                where merchant_id = ? order by version desc limit 1
                """, (rs, row) -> new Policy(rs.getLong(1), rs.getInt(2)), merchantId).stream().findFirst();
    }

    @Override
    public java.util.List<Entry> history(long merchantId, String trustedActor, long orderId, Long before, int limit) {
        access.authorize(merchantId, trustedActor, MerchantPermission.READ);
        if (orderId <= 0 || (before != null && before <= 0) || limit < 1 || limit > 100) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from orders where merchant_id = ? and id = ? and ownership_mode = 'TENANT')
                """, Boolean.class, merchantId, orderId))) {
            throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        }
        return jdbc.query("""
                select id, coalesce(policy_version, 0), failure, retries_used, action, reason, decided_at
                from tenant_recovery_decisions
                where merchant_id = ? and order_id = ? and (cast(? as bigint) is null or id < ?)
                order by id desc limit ?
                """, (rs, row) -> new Entry(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getInt(4),
                rs.getString(5), rs.getString(6), rs.getTimestamp(7).toInstant()),
                merchantId, orderId, before, before, limit);
    }

    @Override
    public boolean publish(long merchantId, String trustedActor, long expectedVersion, int maxRetries) {
        var actor = access.authorize(merchantId, trustedActor, MerchantPermission.WRITE);
        if (expectedVersion < 0 || expectedVersion == Long.MAX_VALUE || maxRetries < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        return jdbc.update("""
                insert into tenant_recovery_policies(merchant_id, version, max_retries, created_by)
                select ?, ?, ?, ?
                where (select coalesce(max(version), 0) from tenant_recovery_policies where merchant_id = ?) = ?
                on conflict (merchant_id, version) do nothing
                """, merchantId, expectedVersion + 1, maxRetries, actor.actorId(), merchantId, expectedVersion) == 1;
    }

    @Override
    public RecoveryDecision assess(long merchantId, String trustedActor, long orderId,
            RecoveryDecision.Failure failure, int retriesUsed, boolean replaySafe) {
        var actor = access.authorize(merchantId, trustedActor, MerchantPermission.WRITE);
        var decision = jdbc.query("""
                select o.recovery_policy_version, p.max_retries
                from orders o left join tenant_recovery_policies p
                    on p.merchant_id = o.merchant_id and p.version = o.recovery_policy_version
                where o.ownership_mode = 'TENANT' and o.merchant_id = ? and o.id = ?
                """, (rs, row) -> {
                    Long version = rs.getObject(1, Long.class);
                    var snapshot = version == null ? null :
                            new RecoveryDecision.Snapshot(merchantId, version, rs.getInt(2));
                    return RecoveryDecision.evaluate(merchantId, snapshot, failure, retriesUsed, replaySafe);
                }, merchantId, orderId).stream().findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST));
        jdbc.update("""
                insert into tenant_recovery_decisions(merchant_id, order_id, policy_version, failure,
                    retries_used, replay_safe, action, reason, actor_id)
                values (?, ?, nullif(?, 0), ?, ?, ?, ?, ?, ?)
                """, merchantId, orderId, decision.version(), decision.failure().name(), retriesUsed,
                replaySafe, decision.action().name(), decision.reason().name(), actor.actorId());
        return decision;
    }
}
