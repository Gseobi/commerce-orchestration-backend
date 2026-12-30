package io.github.gseobi.commerce.orchestration.order.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderHours;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@EnableConfigurationProperties(OrderAdmission.Limits.class)
class OrderAdmission {
    @ConfigurationProperties(prefix = "app.order-quota", ignoreUnknownFields = false)
    record Limits(Map<Long, Integer> merchants) {
        Limits {
            merchants = merchants == null ? Map.of() : Map.copyOf(merchants);
            merchants.forEach((id, max) -> {
                if (id <= 0 || max < 0) {
                    throw new IllegalArgumentException("Invalid daily order quota");
                }
            });
        }
    }

    private final JdbcTemplate jdbc;
    private final OrderHours hours;
    private final Limits limits;

    OrderAdmission(JdbcTemplate jdbc, OrderHours hours, Limits limits) {
        this.jdbc = jdbc;
        this.hours = hours;
        this.limits = limits;
    }

    // Only the successful INSERT enters this check. A refusal rolls back the whole order.
    @Transactional(propagation = Propagation.MANDATORY)
    public void check(long merchant, long order, String timezone) {
        if (!hours.configured(merchant) && !limits.merchants().containsKey(merchant)) {
            return;
        }
        var created = jdbc.queryForObject("""
                select created_at::timestamptz from orders
                where ownership_mode = 'TENANT' and merchant_id = ? and id = ?
                """, java.time.OffsetDateTime.class, merchant, order);
        hours.requireOpen(merchant, timezone, created.toInstant());
        Integer limit = limits.merchants().get(merchant);
        if (limit == null) {
            return;
        }
        // Separate READ COMMITTED statements ensure a waiter sees the prior commit.
        if (!"read committed".equals(jdbc.queryForObject("show transaction_isolation", String.class))) {
            throw new IllegalStateException("Daily order quota requires READ COMMITTED");
        }
        jdbc.queryForObject("select pg_advisory_xact_lock(?)", (rs, row) -> true, -merchant);
        long count = jdbc.queryForObject("""
                select count(*) from orders
                where ownership_mode = 'TENANT' and merchant_id = ?
                    and created_at >= ?::timestamptz::date
                    and created_at < ?::timestamptz::date + 1
                """, Long.class, merchant, created, created);
        if (count > limit) {
            throw new BusinessException(ErrorCode.ORDER_DAILY_LIMIT);
        }
    }
}
