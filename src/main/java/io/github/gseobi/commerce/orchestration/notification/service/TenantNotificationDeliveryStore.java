package io.github.gseobi.commerce.orchestration.notification.service;

import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationTransport.Delivery;
import io.github.gseobi.commerce.orchestration.notification.entity.NotificationEventStatus;
import java.time.Duration;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
class TenantNotificationDeliveryStore {

    private static final String INTENT_SCOPE = """
            ownership_mode = 'TENANT' and event_type = 'SETTLEMENT_REQUESTED' and source_settlement_id is not null
            """;

    private final JdbcTemplate jdbc;
    private final long leaseMillis;

    TenantNotificationDeliveryStore(JdbcTemplate jdbc, @Value("${app.tenant-notification.lease:90s}") Duration lease) {
        this.jdbc = jdbc;
        this.leaseMillis = lease.toMillis();
        if (leaseMillis <= 0) {
            throw new IllegalArgumentException("Tenant notification lease must be positive");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Claim> claimNext() {
        return jdbc.query("""
                with candidate as (
                    select id from notification_events
                    where %s
                      and (status = 'READY' or (status = 'RETRY_SCHEDULED' and next_attempt_at <= current_timestamp))
                    order by coalesce(next_attempt_at, created_at), id
                    limit 1 for update skip locked
                )
                update notification_events event set status = 'PROCESSING', version = version + 1,
                    lease_until = current_timestamp + (? * interval '1 millisecond'),
                    last_attempt_at = current_timestamp, updated_at = current_timestamp
                from candidate where event.id = candidate.id
                returning event.id, event.merchant_id, event.order_id, event.source_settlement_id,
                    event.template_key, event.version, event.retry_count
                """.formatted(INTENT_SCOPE), (rs, row) -> {
                    long id = rs.getLong("id");
                    long merchantId = rs.getLong("merchant_id");
                    return new Claim(new Delivery(merchantId, id, rs.getLong("order_id"),
                            rs.getLong("source_settlement_id"), rs.getString("template_key"),
                            "tenant-settlement-notification:%d:%d".formatted(merchantId, id)),
                            rs.getLong("version"), rs.getInt("retry_count"));
                }, leaseMillis).stream().findFirst();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean complete(Claim claim, NotificationEventStatus status, String failureCode,
            int retryCount, Duration retryDelay) {
        Delivery request = claim.request();
        return jdbc.update("""
                update notification_events
                set status = ?, failure_code = ?, retry_count = ?, lease_until = null,
                    next_attempt_at = case when ? then current_timestamp + (? * interval '1 millisecond') else null end,
                    updated_at = current_timestamp
                where id = ? and merchant_id = ? and %s and status = 'PROCESSING'
                  and version = ? and lease_until > clock_timestamp()
                """.formatted(INTENT_SCOPE), status.name(), failureCode, retryCount, retryDelay != null,
                retryDelay == null ? 0L : retryDelay.toMillis(),
                request.notificationId(), request.merchantId(), claim.version()) == 1;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int expireClaims(int limit) {
        return jdbc.update("""
                with expired as (
                    select id from notification_events where %s
                      and status = 'PROCESSING' and lease_until <= current_timestamp
                    order by lease_until, id
                    limit ? for update skip locked
                )
                update notification_events event
                set status = 'MANUAL_INTERVENTION_REQUIRED', failure_code = 'DELIVERY_LEASE_EXPIRED',
                    version = version + 1, lease_until = null, next_attempt_at = null, updated_at = current_timestamp
                from expired where event.id = expired.id
                """.formatted(INTENT_SCOPE), limit);
    }

    record Claim(Delivery request, long version, int retryCount) {
    }
}
