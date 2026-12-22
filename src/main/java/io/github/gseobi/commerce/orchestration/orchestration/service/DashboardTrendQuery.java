package io.github.gseobi.commerce.orchestration.orchestration.service;

import io.github.gseobi.commerce.orchestration.orchestration.dashboard.MerchantDashboard.Day;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class DashboardTrendQuery {
    private final JdbcClient jdbc;

    record Window(String asOf, LocalDate through) {}

    Window window() {
        return jdbc.sql("select transaction_timestamp(), current_date")
                .query((rs, i) -> new Window(rs.getTimestamp(1).toInstant().toString(),
                        rs.getObject(2, LocalDate.class))).single();
    }

    List<Day> daily(long merchantId, LocalDate through, int days) {
        return jdbc.sql("""
                select cast(created_at as date) as order_day, currency,
                       count(*) as orders, count(approved_amount) as approvals,
                       coalesce(sum(approved_amount), 0.00) as amount
                from merchant_dashboard_order_facts
                where merchant_id = :merchant and created_at >= :start and created_at < :endExclusive
                group by order_day, currency
                order by order_day, currency
                """)
                .param("merchant", merchantId)
                .param("start", through.minusDays(days - 1L).atStartOfDay())
                .param("endExclusive", through.plusDays(1).atStartOfDay())
                .query((rs, i) -> new Day(rs.getString("order_day"), rs.getString("currency"),
                        rs.getLong("orders"), rs.getLong("approvals"),
                        rs.getBigDecimal("amount").setScale(2).toPlainString())).list();
    }
}
