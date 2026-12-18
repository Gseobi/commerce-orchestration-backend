package io.github.gseobi.commerce.orchestration.notification.service;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.REQUIRES_NEW)
class StockWebhookStore {
    private final JdbcTemplate jdbc;

    record Claim(long movementId, int attempts, String payload) {}

    public int expireClaims(long merchant) {
        return jdbc.update("""
                with expired as (
                    select i.movement_id from stock_shortage_notification_inbox i
                    join inventory_shortage_events e using (movement_id)
                    where e.merchant_id = ? and i.status = 'PROCESSING'
                      and i.lease_until <= statement_timestamp()
                    order by i.lease_until, i.movement_id limit 20 for update of i skip locked
                )
                update stock_shortage_notification_inbox i set status = 'REVIEW',
                    failure_code = 'LEASE_EXPIRED', lease_until = null
                from expired where i.movement_id = expired.movement_id
                """, merchant);
    }

    public Optional<Claim> claim(long merchant, String destination) {
        return jdbc.query("""
                with candidate as (
                    select i.movement_id from stock_shortage_notification_inbox i
                    join inventory_shortage_events e using (movement_id)
                    join merchants m on m.id = e.merchant_id
                    join stores s on s.id = e.store_id and s.merchant_id = m.id
                    where e.merchant_id = ? and m.status = 'ACTIVE' and s.status = 'ACTIVE'
                      and i.status in ('READY','RETRY') and i.next_attempt_at <= current_timestamp
                      and (i.destination_hash is null or i.destination_hash = ?)
                    order by i.next_attempt_at, i.movement_id limit 1 for update of i skip locked
                )
                update stock_shortage_notification_inbox i set status = 'PROCESSING',
                    destination_hash = ?, attempts = attempts + 1, next_attempt_at = null,
                    lease_until = current_timestamp + interval '60 seconds'
                from inventory_shortage_events e join candidate c using (movement_id)
                where i.movement_id = e.movement_id
                returning i.movement_id, i.attempts, json_build_object(
                    'movementId', e.movement_id, 'merchantId', e.merchant_id, 'storeId', e.store_id,
                    'skuId', e.sku_id, 'threshold', e.threshold, 'availableAfter', e.available_after,
                    'occurredAt', e.created_at)::text
                """, (rs, row) -> new Claim(rs.getLong(1), rs.getInt(2), rs.getString(3)),
                merchant, destination, destination).stream().findFirst();
    }

    public void finish(Claim claim, int response) {
        boolean accepted = response >= 200 && response < 300;
        boolean retry = response == 429 && claim.attempts() < 3;
        String failure = response == 0 ? "OUTCOME_UNKNOWN" : "HTTP_" + response;
        jdbc.update("""
                update stock_shortage_notification_inbox
                set status = ?, failure_code = ?, lease_until = null,
                    accepted_at = case when ? then current_timestamp end,
                    next_attempt_at = case when ? then current_timestamp + (? * interval '30 seconds') end
                where movement_id = ? and status = 'PROCESSING' and attempts = ? and lease_until > clock_timestamp()
                """, accepted ? "ACCEPTED" : retry ? "RETRY" : "REVIEW", accepted ? null : failure,
                accepted, retry, claim.attempts(), claim.movementId(), claim.attempts());
    }
}
