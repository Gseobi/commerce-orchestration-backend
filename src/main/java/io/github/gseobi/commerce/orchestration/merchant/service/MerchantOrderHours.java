package io.github.gseobi.commerce.orchestration.merchant.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderHours;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;

@Service
@EnableConfigurationProperties(MerchantOrderHours.Policy.class)
class MerchantOrderHours implements OrderHours {
    private final Policy policy;

    MerchantOrderHours(Policy policy) {
        this.policy = policy;
    }

    @Override
    public boolean configured(long merchantId) {
        return policy.merchants().containsKey(merchantId);
    }

    @Override
    public void requireOpen(long merchantId, String timezone, Instant at) {
        Schedule schedule = policy.merchants().get(merchantId);
        if (schedule == null) {
            return;
        }
        var local = at.atZone(ZoneId.of(timezone));
        if (!schedule.accepts(local.toLocalDate(), local.toLocalTime())) {
            throw new BusinessException(ErrorCode.ORDER_ACCEPTANCE_CLOSED);
        }
    }

    @ConfigurationProperties(prefix = "app.order-hours", ignoreUnknownFields = false)
    record Policy(Map<Long, Schedule> merchants) {
        Policy {
            merchants = merchants == null ? Map.of() : Map.copyOf(merchants);
            if (merchants.keySet().stream().anyMatch(id -> id <= 0)) {
                throw new IllegalArgumentException("Merchant IDs must be positive");
            }
        }
    }

    record Schedule(Set<DayOfWeek> days,
                    @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime opens,
                    @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime closes,
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) Set<LocalDate> holidays) {
        Schedule {
            if (days == null || days.isEmpty() || opens == null || closes == null || opens.equals(closes)) {
                throw new IllegalArgumentException("Order hours require weekdays and distinct start and end times");
            }
            days = Set.copyOf(days);
            holidays = holidays == null ? Set.of() : Set.copyOf(holidays);
        }

        boolean accepts(LocalDate date, LocalTime time) {
            if (holidays.contains(date)) {
                return false;
            }
            // An overnight window belongs to its opening weekday. Holidays veto either date.
            if (opens.isAfter(closes) && time.isBefore(closes)) {
                LocalDate previous = date.minusDays(1);
                return days.contains(previous.getDayOfWeek()) && !holidays.contains(previous);
            }
            return days.contains(date.getDayOfWeek()) && !time.isBefore(opens)
                    && (opens.isAfter(closes) || time.isBefore(closes));
        }
    }
}
