package io.github.gseobi.commerce.orchestration.order.service;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderQuery;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderView;
import io.github.gseobi.commerce.orchestration.order.repository.TenantOrderReadRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class TenantOrderQueryService implements TenantOrderQuery {

    private static final int PAGE_SIZE = 20;
    private final TenantOrderReadRepository repository;

    @Override
    public Page listOrders(long merchantId, long before) {
        if (merchantId <= 0 || before < 0) {
            throw new IllegalArgumentException("Positive merchantId and non-negative cursor are required.");
        }
        var rows = repository.findOwnedPage(merchantId, before, PAGE_SIZE + 1);
        var items = rows.stream().limit(PAGE_SIZE)
                .map(row -> new Summary(row.getOrderId().toString(), row.getStatus(),
                        row.getTotalAmount().toPlainString(), row.getCurrency()))
                .toList();
        return new Page(items, rows.size() > PAGE_SIZE ? items.getLast().orderId() : null);
    }

    @Override
    public TenantOrderView getOrder(Long merchantId, Long orderId) {
        if (merchantId == null || merchantId <= 0 || orderId == null || orderId <= 0) {
            throw new IllegalArgumentException("Positive merchantId and orderId are required.");
        }
        return repository.findOwnedOrder(merchantId, orderId)
                .map(row -> new TenantOrderView(row.getMerchantId(), row.getOrderId(), row.getStatus(),
                        row.getTotalAmount(), row.getCurrency()))
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));
    }
}
