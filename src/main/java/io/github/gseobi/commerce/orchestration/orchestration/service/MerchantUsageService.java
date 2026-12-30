package io.github.gseobi.commerce.orchestration.orchestration.service;

import io.github.gseobi.commerce.orchestration.orchestration.dashboard.MerchantUsage;
import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class MerchantUsageService implements MerchantUsage {
    private final JdbcClient jdbc;
    private final BigDecimal orderRate;
    private final BigDecimal eventRate;

    MerchantUsageService(JdbcClient jdbc, @Value("${app.usage.krw-per-order:0}") BigDecimal orderRate,
            @Value("${app.usage.krw-per-event:0}") BigDecimal eventRate) {
        if (orderRate.signum() < 0 || eventRate.signum() < 0) {
            throw new IllegalArgumentException("Usage rates must be nonnegative");
        }
        this.jdbc = jdbc;
        this.orderRate = orderRate;
        this.eventRate = eventRate;
    }

    @Override
    @Transactional(readOnly = true)
    public Summary today(long merchantId) {
        return jdbc.sql("""
                select current_date as usage_day,
                    (select count(*) from orders where ownership_mode = 'TENANT' and merchant_id = :merchant
                        and created_at >= current_date and created_at < current_date + 1) as orders_today,
                    count(*) as events, coalesce(sum(octet_length(payload)), 0) as bytes
                from outbox_events where ownership_mode = 'TENANT' and merchant_id = :merchant
                    and created_at >= current_date and created_at < current_date + 1
                """).param("merchant", merchantId).query((rs, row) -> {
            long orders = rs.getLong("orders_today");
            long events = rs.getLong("events");
            BigDecimal cost = orderRate.multiply(BigDecimal.valueOf(orders))
                    .add(eventRate.multiply(BigDecimal.valueOf(events)));
            return new Summary(rs.getString("usage_day"), orders, events, rs.getLong("bytes"),
                    orderRate.signum() == 0 && eventRate.signum() == 0 ? null : cost.toPlainString());
        }).single();
    }
}
