package io.github.gseobi.commerce.orchestration.merchant.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantAccessApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderHours;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderHoursManagement;
import io.github.gseobi.commerce.orchestration.merchant.service.MerchantOrderHours.Schedule;
import java.time.*;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Primary
@RequiredArgsConstructor
class PublishedOrderHours implements OrderHours, OrderHoursManagement {
    private final JdbcClient jdbc;
    private final MerchantAccessApplication access;
    private final MerchantOrderHours.Policy defaults;

    @Override
    public boolean configured(long merchant) {
        return defaults.merchants().containsKey(merchant) || jdbc.sql(
                "select exists(select 1 from merchant_order_hours where merchant_id = ?)")
                .param(merchant).query(Boolean.class).single();
    }

    @Override
    public void requireOpen(long merchant, String timezone, Instant at) {
        Hours current = load(merchant);
        if (current.enabled()) {
            var local = at.atZone(ZoneId.of(timezone));
            if (!schedule(current).accepts(local.toLocalDate(), local.toLocalTime())) {
                throw new BusinessException(ErrorCode.ORDER_ACCEPTANCE_CLOSED);
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Hours current(long merchant, String actor) {
        access.authorize(merchant, actor, MerchantPermission.READ);
        return load(merchant);
    }

    private Hours load(long merchant) {
        return jdbc.sql("""
                select version, enabled, weekdays, opens, closes, holidays
                from merchant_order_hours where merchant_id = ? order by version desc limit 1
                """).param(merchant).query((rs, n) -> new Hours(rs.getLong(1), rs.getBoolean(2),
                        split(rs.getString(3)), rs.getString(4), rs.getString(5), split(rs.getString(6))))
                .optional().orElseGet(() -> {
                    Schedule s = defaults.merchants().get(merchant);
                    return s == null ? new Hours(0, false, List.of(), "09:00", "18:00", List.of())
                            : new Hours(0, true, s.days().stream().sorted().map(Enum::name).toList(),
                                    s.opens().toString(), s.closes().toString(),
                                    s.holidays().stream().sorted().map(LocalDate::toString).toList());
                });
    }

    private List<String> split(String value) {
        return value.isEmpty() ? List.of() : List.of(value.split(","));
    }

    private Schedule schedule(Hours value) {
        Set<DayOfWeek> days = value.days().stream().map(DayOfWeek::valueOf).collect(Collectors.toSet());
        Set<LocalDate> holidays = value.holidays().stream().map(LocalDate::parse).collect(Collectors.toSet());
        LocalTime start = LocalTime.parse(value.opens());
        LocalTime end = LocalTime.parse(value.closes());
        if (start.equals(end) || days.size() != value.days().size() || holidays.size() != value.holidays().size()
                || holidays.size() > 100) {
            throw new IllegalArgumentException();
        }
        return value.enabled() ? new Schedule(days, start, end, holidays) : null;
    }

    @Override
    @Transactional
    public Hours publish(long merchant, String actor, Hours input) {
        access.authorize(merchant, actor, MerchantPermission.WRITE);
        try {
            if (input.version() < 0 || input.version() >= 9007199254740991L
                    || !input.opens().matches("[0-9]{2}:[0-9]{2}") || !input.closes().matches("[0-9]{2}:[0-9]{2}")
                    || input.holidays().stream().anyMatch(day -> day.length() != 10)) {
                throw new IllegalArgumentException();
            }
            schedule(input);
        } catch (DateTimeException | IllegalArgumentException invalid) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        int changed = jdbc.sql("""
                insert into merchant_order_hours(merchant_id, version, enabled, weekdays, opens, closes, holidays, changed_by)
                select ?, ?, ?, ?, ?, ?, ?, ?
                where coalesce((select max(version) from merchant_order_hours where merchant_id = ?), 0) = ?
                on conflict (merchant_id, version) do nothing
                """).params(merchant, input.version() + 1, input.enabled(), String.join(",", input.days()),
                        input.opens(), input.closes(), String.join(",", input.holidays()), actor, merchant, input.version())
                .update();
        if (changed != 1) {
            throw new BusinessException(ErrorCode.ORDER_HOURS_CONFLICT);
        }
        return new Hours(input.version() + 1, input.enabled(), input.days(), input.opens(), input.closes(), input.holidays());
    }
}
