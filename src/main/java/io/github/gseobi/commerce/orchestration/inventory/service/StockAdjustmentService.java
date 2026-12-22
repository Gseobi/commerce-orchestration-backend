package io.github.gseobi.commerce.orchestration.inventory.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.StockAdjustments;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances.StockBalance;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderStoreAccess;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
class StockAdjustmentService implements StockAdjustments {
    private final JdbcClient jdbc;
    private final OrderStoreAccess stores;

    private JdbcClient.StatementSpec scoped(Scope s, String sql) {
        return jdbc.sql(sql).param("m", s.merchant()).param("s", s.store()).param("k", s.sku());
    }

    @Override
    public void apply(Scope s, String actor, Change c) {
        if (c.reference() == null || !c.reference().matches("[A-Za-z0-9_-]{1,64}") || c.kind() == null
                || c.expected() < 0 || c.quantity() < 0 || (c.kind() != Kind.COUNT && c.quantity() == 0)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        stores.lockActiveStore(s.merchant(), s.store());
        StockBalance balance = scoped(s, """
                select on_hand, reserved from inventory_stock_balances
                where merchant_id=:m and store_id=:s and sku_id=:k for update
                """).query((rs, i) -> new StockBalance(rs.getLong(1), rs.getLong(2)))
                .optional().orElseThrow(() -> new BusinessException(ErrorCode.STOCK_BALANCE_NOT_FOUND));

        // Replays use the original snapshot, even after later movements.
        var replay = scoped(s, """
                select actor_id=:actor and kind=:kind and quantity=:qty and previous=:expected
                from inventory_manual_adjustments
                where merchant_id=:m and store_id=:s and sku_id=:k and reference=:ref
                """).param("ref", c.reference()).param("actor", actor).param("kind", c.kind().name())
                .param("qty", c.quantity()).param("expected", c.expected()).query(Boolean.class).optional();
        if (replay.isPresent()) {
            if (!replay.get()) throw new BusinessException(ErrorCode.STOCK_CHANGE_CONFLICT);
            return;
        }
        if (balance.onHand() != c.expected()) throw new BusinessException(ErrorCode.STOCK_CHANGE_CONFLICT);
        if (c.kind() == Kind.IN && c.quantity() > Long.MAX_VALUE - balance.onHand()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        long next = switch (c.kind()) {
            case IN -> balance.onHand() + c.quantity();
            case OUT -> balance.onHand() - c.quantity();
            case COUNT -> c.quantity();
        };
        if (next < balance.reserved()) throw new BusinessException(ErrorCode.INSUFFICIENT_STOCK);
        scoped(s, """
                update inventory_stock_balances set on_hand=:next
                where merchant_id=:m and store_id=:s and sku_id=:k
                """).param("next", next).update();
        scoped(s, """
                insert into inventory_manual_adjustments
                (merchant_id, store_id, sku_id, reference, actor_id, kind, quantity, previous, resulting)
                values (:m,:s,:k,:ref,:actor,:kind,:qty,:expected,:next)
                """).param("ref", c.reference()).param("actor", actor).param("kind", c.kind().name())
                .param("qty", c.quantity()).param("expected", c.expected()).param("next", next).update();
    }

    @Override
    public List<Entry> history(Scope s, long before) {
        stores.lockActiveStore(s.merchant(), s.store());
        return scoped(s, """
                select id, reference, kind, quantity, previous, resulting, created_at
                from inventory_manual_adjustments
                where merchant_id=:m and store_id=:s and sku_id=:k and (:before=0 or id < :before)
                order by id desc limit 20
                """).param("before", before).query((rs, i) -> new Entry(rs.getString(1), rs.getString(2),
                        Kind.valueOf(rs.getString(3)), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getTimestamp(7).toInstant())).list();
    }
}
