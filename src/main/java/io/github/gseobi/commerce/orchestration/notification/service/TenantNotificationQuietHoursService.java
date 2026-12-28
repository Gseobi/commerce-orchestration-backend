package io.github.gseobi.commerce.orchestration.notification.service;

import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationQuietHours;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class TenantNotificationQuietHoursService implements TenantNotificationQuietHours {
    private final JdbcTemplate jdbc;

    @Override
    public void configure(long merchantId, LocalTime start, LocalTime end) {
        if (!minuteAligned(start) || !minuteAligned(end) || start.equals(end)) {
            throw new IllegalArgumentException("Distinct start and end minutes are required");
        }
        int updated = jdbc.update("""
                insert into tenant_notification_quiet_hours(merchant_id, zone_name, starts_at, ends_at)
                select m.id, m.timezone, ?, ? from merchants m
                where m.id = ? and m.status = 'ACTIVE'
                  and exists (select 1 from pg_timezone_names z where z.name = m.timezone)
                on conflict (merchant_id) do update set zone_name = excluded.zone_name,
                    starts_at = excluded.starts_at, ends_at = excluded.ends_at
                """, start, end, merchantId);
        if (updated != 1) {
            throw new IllegalArgumentException("Active merchant with a supported named time zone required");
        }
    }

    private boolean minuteAligned(LocalTime time) {
        return time != null && time.equals(time.truncatedTo(ChronoUnit.MINUTES));
    }

    @Override
    public void disable(long merchantId) {
        jdbc.update("delete from tenant_notification_quiet_hours where merchant_id = ?", merchantId);
    }
}
