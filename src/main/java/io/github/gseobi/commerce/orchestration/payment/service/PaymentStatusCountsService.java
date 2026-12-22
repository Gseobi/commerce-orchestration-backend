package io.github.gseobi.commerce.orchestration.payment.service;

import io.github.gseobi.commerce.orchestration.payment.api.PaymentStatusCounts;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class PaymentStatusCountsService implements PaymentStatusCounts {
    private final JdbcClient jdbc;

    @Override
    public Map<String, Long> count(long merchantId) {
        return jdbc.sql("""
                select status, count(*) as total from (
                    select distinct on (order_id) status
                    from payments
                    where ownership_mode = 'TENANT' and merchant_id = :merchant
                    order by order_id, id desc
                ) latest group by status
                """).param("merchant", merchantId)
                .query((row, index) -> Map.entry(row.getString("status"), row.getLong("total")))
                .list().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
