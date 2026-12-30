package io.github.gseobi.commerce.orchestration.order.service;

import io.github.gseobi.commerce.orchestration.catalog.api.CatalogOrderRead;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockReservations;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockReservations.Demand;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderStoreAccess;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantLineOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantLineOrderView;
import io.github.gseobi.commerce.orchestration.order.api.TenantLineOrderView.LineSnapshot;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderPaymentClaim;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderPaymentTransition;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderQuery;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderView;
import io.github.gseobi.commerce.orchestration.order.entity.OrderStatus;
import io.github.gseobi.commerce.orchestration.order.repository.TenantOrderWriteRepository;
import io.github.gseobi.commerce.orchestration.order.repository.TenantOrderWriteRepository.CreationMatch;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
class TenantOrderCommandService implements TenantOrderCommands, TenantOrderPaymentClaim, TenantOrderPaymentTransition {

    private final OrderStoreAccess stores;
    private final CatalogOrderRead catalog;
    private final TenantStockReservations inventory;
    private final TenantOrderWriteRepository orders;
    private final TenantOrderQuery query;
    private final OrderAdmission admission;
    private final OrderCommandMetrics metrics;

    @Override
    public TenantOrderView create(Long merchantId, CreateTenantOrderCommand command) {
        metrics.begin();
        validateCreation(merchantId, command);
        var store = stores.lockActiveStore(merchantId, command.storeId());
        long orderId = orders.insert(merchantId, command, store.timezone(), store.recoveryPolicy());
        admission.check(merchantId, orderId, store.timezone());
        return query.getOrder(merchantId, orderId);
    }

    @Override
    public TenantOrderView createIdempotently(Long merchantId, UUID requestId, CreateTenantOrderCommand command) {
        metrics.begin();
        validateCreation(merchantId, command);
        requireRequestId(requestId);

        var existing = orders.findCreationRequest(merchantId, requestId, command);
        if (existing.isPresent()) {
            return replay(merchantId, existing.orElseThrow());
        }

        var store = stores.lockActiveStore(merchantId, command.storeId());
        var inserted = orders.insertIfAbsent(merchantId, requestId, command, store.timezone(), store.recoveryPolicy());
        if (inserted.isPresent()) {
            admission.check(merchantId, inserted.orElseThrow(), store.timezone());
            return query.getOrder(merchantId, inserted.orElseThrow());
        }

        // At READ COMMITTED, the next statement can see the concurrent insert that won.
        return replay(merchantId, orders.findCreationRequest(merchantId, requestId, command).orElseThrow());
    }

    private TenantOrderView replay(long merchantId, CreationMatch existing) {
        if (!existing.sameInput()) {
            throw new BusinessException(ErrorCode.ORDER_CREATION_REQUEST_CONFLICT);
        }
        return query.getOrder(merchantId, existing.orderId());
    }

    @Override
    public TenantLineOrderView createLineOrder(Long merchantId, UUID requestId, CreateTenantLineOrderCommand command) {
        metrics.begin();
        if (command == null) {
            throw new IllegalArgumentException("Order command is required.");
        }
        validateInputScope(merchantId, command.storeId(), command.customerId());
        requireRequestId(requestId);

        var quantities = normalizeQuantities(command.items());
        var existing = orders.findLineCreationRequest(merchantId, requestId, command.storeId(), command.customerId());
        if (existing.isPresent()) {
            return replayLines(merchantId, existing.orElseThrow(), quantities);
        }

        var store = stores.lockActiveStore(merchantId, command.storeId());
        // The TreeMap iteration order keeps shared SKU locks consistent between concurrent orders.
        List<LineSnapshot> lines = quantities.entrySet().stream().map(entry -> {
            var sku = catalog.lockSellableSku(merchantId, entry.getKey());
            return new LineSnapshot(sku.skuId(), sku.skuCode(), sku.productName(), entry.getValue(),
                    sku.unitPrice(), sku.currency());
        }).toList();

        String currency = lines.getFirst().currency();
        if (lines.stream().anyMatch(line -> !currency.equals(line.currency()))) {
            throw new IllegalArgumentException("Order lines must share one currency.");
        }
        BigDecimal total = lines.stream()
                .map(line -> line.unitPrice().multiply(BigDecimal.valueOf(line.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        validateAmount(total);

        var header = new CreateTenantOrderCommand(command.storeId(), command.customerId(), total, currency);
        var inserted = orders.insertIfAbsent(merchantId, requestId, header, store.timezone(), store.recoveryPolicy());
        if (inserted.isEmpty()) {
            return replayLines(merchantId,
                    orders.findLineCreationRequest(merchantId, requestId, command.storeId(), command.customerId())
                            .orElseThrow(),
                    quantities);
        }

        long orderId = inserted.orElseThrow();
        admission.check(merchantId, orderId, store.timezone());
        lines.forEach(line -> orders.insertLine(merchantId, orderId, line));
        inventory.reserve(merchantId, command.storeId(), orderId,
                lines.stream().map(line -> new Demand(line.skuId(), line.quantity())).toList());
        return new TenantLineOrderView(query.getOrder(merchantId, orderId), lines);
    }

    private TenantLineOrderView replayLines(long merchantId, CreationMatch existing, Map<Long, Integer> quantities) {
        if (!existing.sameInput()) {
            throw new BusinessException(ErrorCode.ORDER_CREATION_REQUEST_CONFLICT);
        }
        var lines = orders.findLines(merchantId, existing.orderId());
        if (lines.size() != quantities.size()
                || lines.stream().anyMatch(line -> !Integer.valueOf(line.quantity()).equals(quantities.get(line.skuId())))) {
            throw new BusinessException(ErrorCode.ORDER_CREATION_REQUEST_CONFLICT);
        }
        return new TenantLineOrderView(query.getOrder(merchantId, existing.orderId()), lines);
    }

    private Map<Long, Integer> normalizeQuantities(List<CreateTenantLineOrderCommand.Item> items) {
        Map<Long, Integer> quantities = new TreeMap<>();
        try {
            for (var item : items) {
                quantities.merge(item.skuId(), item.quantity(), Math::addExact);
            }
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException("Order line quantity overflow.", overflow);
        }
        return quantities;
    }

    private void requireRequestId(UUID requestId) {
        if (requestId == null) {
            throw new IllegalArgumentException("Creation request ID is required.");
        }
    }

    private void validateCreation(Long merchantId, CreateTenantOrderCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("Order command is required.");
        }
        validateInputScope(merchantId, command.storeId(), command.customerId());
        validateAmount(command.totalAmount());
        if (command.currency() == null || !command.currency().matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("Currency must be a three-letter uppercase code.");
        }
    }

    private void validateInputScope(Long merchantId, Long storeId, String customerId) {
        requirePositive(merchantId);
        requirePositive(storeId);
        if (customerId == null || customerId.isBlank() || customerId.length() > 100 || customerId.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Invalid customer identifier.");
        }
    }

    private void validateAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2
                || (long) amount.precision() - amount.scale() > 16) {
            throw new IllegalArgumentException("Amount must fit a positive numeric(18,2) without rounding.");
        }
    }

    @Override
    public TenantOrderView cancelCreated(Long merchantId, Long orderId) {
        requirePositive(merchantId);
        requirePositive(orderId);
        if (orders.cancelCreated(merchantId, orderId) == 1) {
            inventory.release(merchantId, orderId);
        }
        TenantOrderView order = query.getOrder(merchantId, orderId);
        if (!OrderStatus.CANCELLED.name().equals(order.status())) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
        }
        return order;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public TenantOrderView claimPayment(Long merchantId, Long orderId) {
        requirePositive(merchantId);
        requirePositive(orderId);
        int updated = orders.claimPayment(merchantId, orderId);
        TenantOrderView order = query.getOrder(merchantId, orderId);
        if (updated != 1) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
        }
        var demand = paymentDemand(merchantId, orderId);
        if (!demand.isEmpty() && !inventory.hasActiveReservation(merchantId, orderId, demand)) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
        }
        return order;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void markPaid(long merchantId, long orderId, BigDecimal amount, String currency) {
        applyPaymentOutcome(merchantId, orderId, amount, currency, true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void markPaymentFailed(long merchantId, long orderId, BigDecimal amount, String currency) {
        applyPaymentOutcome(merchantId, orderId, amount, currency, false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void settlePaymentReservation(long merchantId, long orderId, boolean approved) {
        var demand = paymentDemand(merchantId, orderId);
        if (demand.isEmpty()) {
            return;
        }
        if (!inventory.hasActiveReservation(merchantId, orderId, demand)
                || !(approved ? inventory.commit(merchantId, orderId) : inventory.release(merchantId, orderId))) {
            throw new BusinessException(ErrorCode.INVALID_STOCK_RESERVATION);
        }
    }

    private void applyPaymentOutcome(long merchantId, long orderId, BigDecimal amount, String currency,
                                     boolean approved) {
        if (orders.applyPaymentOutcome(merchantId, orderId, amount, currency, approved) != 1) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_STATE);
        }
    }

    private List<Demand> paymentDemand(long merchantId, long orderId) {
        return orders.findLines(merchantId, orderId).stream()
                .map(line -> new Demand(line.skuId(), line.quantity())).toList();
    }

    private void requirePositive(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("Positive identifiers are required.");
        }
    }
}
