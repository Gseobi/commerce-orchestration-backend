package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import io.github.gseobi.commerce.orchestration.inventory.api.ReservationQuery;
import io.github.gseobi.commerce.orchestration.inventory.api.InventoryOverview;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances.StockBalance;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantLineOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantLineOrderCommand.Item;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantLineOrderView.LineSnapshot;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderPaymentClaim;
import io.github.gseobi.commerce.orchestration.order.repository.OrderRepository;
import io.github.gseobi.commerce.orchestration.order.repository.TenantOrderWriteRepository;
import io.github.gseobi.commerce.orchestration.merchant.api.RecoveryDecision;
import io.github.gseobi.commerce.orchestration.merchant.entity.MerchantMembership;
import io.github.gseobi.commerce.orchestration.merchant.entity.MembershipRole;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantMembershipRepository;
import io.github.gseobi.commerce.orchestration.order.api.OrderRecovery;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest(properties = "app.order-quota.merchants[90001]=1")
class TenantOrderCommandIntegrationTest extends TestcontainersIntegrationSupport {

    @Autowired private TenantOrderCommands commands;
    @Autowired private TenantOrderPaymentClaim paymentClaim;
    @Autowired private TenantCatalogApplication catalog;
    @Autowired private TenantStockBalances stock;
    @Autowired private ReservationQuery reservations;
    @Autowired private InventoryOverview inventoryOverview;
    @Autowired private TenantOrderWriteRepository orderWrites;
    @Autowired private MerchantApplication merchants;
    @Autowired private OrderRepository legacyOrders;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void dailyQuotaSerializesCompetingRequestsAndAllowsReplay() throws Exception {
        long owner = 90001L;
        jdbc.update("""
                insert into merchants(id,code,name,status,timezone,default_recovery_policy,created_at,updated_at)
                values (?, 'QUOTA', 'Quota', 'ACTIVE', 'UTC', 'MANUAL_REVIEW', now(), now())
                """, owner);
        var input = command(store(owner));
        var gate = new java.util.concurrent.CyclicBarrier(2);
        var winners = new java.util.ArrayList<UUID>();
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<UUID>>();
            for (int i = 0; i < 2; i++) {
                tasks.add(executor.submit(() -> {
                    UUID key = UUID.randomUUID();
                    gate.await(10, TimeUnit.SECONDS);
                    try {
                        commands.createIdempotently(owner, key, input);
                        return key;
                    } catch (BusinessException ex) {
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORDER_DAILY_LIMIT);
                        return null;
                    }
                }));
            }
            for (var task : tasks) {
                UUID winner = task.get(20, TimeUnit.SECONDS);
                if (winner != null) {
                    winners.add(winner);
                }
            }
        }
        assertThat(winners).hasSize(1);
        commands.createIdempotently(owner, winners.getFirst(), input);
        assertError(() -> commands.create(owner, input), ErrorCode.ORDER_DAILY_LIMIT);
        assertThat(jdbc.queryForObject("select count(*) from orders where merchant_id = ?", Long.class, owner))
                .isEqualTo(1L);
        long other = merchant("OTHER");
        commands.create(other, command(store(other)));
    }

    @Test
    void concurrentPolicyEditorsCannotOverwriteTheWinningVersion(
            @Autowired OrderRecovery recovery, @Autowired MerchantMembershipRepository memberships) throws Exception {
        long owner = merchant("RACE");
        long shop = store(owner);
        memberships.saveAndFlush(new MerchantMembership(owner, "first", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(owner, "second", MembershipRole.OPERATOR));
        assertThat(recovery.publish(owner, "first", 0, 3)).isTrue();
        var gate = new java.util.concurrent.CyclicBarrier(2);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var writes = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (String actor : List.of("first", "second")) {
                writes.add(pool.submit(() -> {
                    var original = recovery.current(owner, actor).orElseThrow();
                    gate.await(10, TimeUnit.SECONDS);
                    return recovery.publish(owner, actor, original.version(), actor.equals("first") ? 0 : 5);
                }));
            }
            boolean firstWon = writes.get(0).get(15, TimeUnit.SECONDS);
            assertThat(writes.get(1).get(15, TimeUnit.SECONDS)).isEqualTo(!firstWon);
            assertThat(recovery.current(owner, "first")).contains(new OrderRecovery.Policy(2, firstWon ? 0 : 5));
            assertThat(jdbc.queryForList("""
                    select created_by from tenant_recovery_policies where merchant_id = ? order by version
                    """, String.class, owner)).containsExactly("first", firstWon ? "first" : "second");
            long order = commands.create(owner, command(shop)).orderId();
            var decision = recovery.assess(owner, "first", order,
                    RecoveryDecision.Failure.SETTLEMENT_PUBLISH_FAILED, 0, true);
            assertThat(decision.version()).isEqualTo(2);
            assertThat(decision.action()).isEqualTo(firstWon
                    ? RecoveryDecision.Action.MANUAL_REVIEW : RecoveryDecision.Action.RETRY);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void freezesRecoveryPolicyAcrossEditsAndAuditsOnlyAuthorizedDecisions(
            @Autowired OrderRecovery recovery, @Autowired MerchantMembershipRepository memberships) {
        long owner = merchant("A"), foreign = merchant("B"), storeId = store(owner);
        memberships.saveAndFlush(new MerchantMembership(owner, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(foreign, "operator", MembershipRole.OPERATOR));
        memberships.saveAndFlush(new MerchantMembership(owner, "viewer", MembershipRole.VIEWER));
        long legacy = commands.create(owner, command(storeId)).orderId();
        assertError(() -> recovery.publish(owner, "viewer", 0, 5), ErrorCode.FORBIDDEN);
        assertThat(recovery.publish(owner, "operator", 0, 2)).isTrue();
        assertThat(recovery.publish(owner, "operator", 0, 5)).isFalse();
        UUID key = UUID.randomUUID();
        long order = commands.createIdempotently(owner, key, command(storeId)).orderId();
        assertThat(recovery.publish(owner, "operator", 1, 0)).isTrue();
        assertThat(commands.createIdempotently(owner, key, command(storeId)).orderId()).isEqualTo(order);
        long latest = commands.create(owner, command(storeId)).orderId();
        var failure = RecoveryDecision.Failure.SETTLEMENT_PUBLISH_FAILED;
        assertError(() -> recovery.assess(foreign, "operator", order, failure, 1, true), ErrorCode.BAD_REQUEST);
        assertError(() -> recovery.assess(owner, "viewer", order, failure, 1, true), ErrorCode.FORBIDDEN);
        assertThat(recovery.assess(owner, "operator", legacy, failure, 1, true).reason())
                .isEqualTo(RecoveryDecision.Reason.POLICY_MISSING);
        assertThat(recovery.assess(owner, "operator", order, failure, 1, true).action())
                .isEqualTo(RecoveryDecision.Action.RETRY);
        assertThat(recovery.assess(owner, "operator", latest, failure, 1, true).reason())
                .isEqualTo(RecoveryDecision.Reason.RETRIES_DISABLED);
        assertThat(jdbc.queryForList("""
                select coalesce(policy_version, 0) from tenant_recovery_decisions
                where actor_id = 'operator' order by id
                """, Long.class)).containsExactly(0L, 1L, 2L);
        assertThatThrownBy(() -> jdbc.update("update orders set recovery_policy_version = 2 where id = ?", order))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("delete from tenant_recovery_decisions"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update tenant_recovery_policies set max_retries = 3"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void createsTenantOrderAndKeepsOriginalStoreSnapshot() {
        long merchant = merchant("A");
        long store = store(merchant);
        var order = commands.create(merchant, command(store));

        assertThat(order.merchantId()).isEqualTo(merchant);
        assertThat(order.status()).isEqualTo("CREATED");
        assertThat(order.totalAmount()).isEqualByComparingTo("10.25");
        assertThat(legacyOrders.findById(order.orderId())).isEmpty();
        jdbc.update("update stores set timezone = 'UTC' where id = ?", store);
        var row = jdbc.queryForMap("""
                select store_id, store_timezone, store_recovery_policy from orders where id = ?
                """, order.orderId());
        assertThat(row).containsEntry("store_id", store)
                .containsEntry("store_timezone", "Asia/Seoul")
                .containsEntry("store_recovery_policy", "MANUAL_REVIEW");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isZero();
    }

    @Test
    void replaysCurrentStateWithoutRevalidatingStoreAndRejectsDifferentInput() {
        long merchant = merchant("A"), store = store(merchant);
        UUID key = UUID.randomUUID();
        var original = commands.createIdempotently(merchant, key, command(store));
        commands.cancelCreated(merchant, original.orderId());
        jdbc.update("update stores set status = 'INACTIVE' where id = ?", store);

        var replay = commands.createIdempotently(merchant, key, command(store));
        assertThat(replay.orderId()).isEqualTo(original.orderId());
        assertThat(replay.status()).isEqualTo("CANCELLED");
        var changed = new CreateTenantOrderCommand(store, command(store).customerId(), BigDecimal.TEN, "KRW");
        assertError(() -> commands.createIdempotently(merchant, key, changed),
                ErrorCode.ORDER_CREATION_REQUEST_CONFLICT);
        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isZero();
        assertThatThrownBy(() -> jdbc.update("update orders set total_amount = 20 where id = ?", original.orderId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void concurrentReplaysInsertOneOrderAndDifferentMerchantCanReuseKey() throws Exception {
        long merchant = merchant("A"), store = store(merchant);
        UUID key = UUID.randomUUID();
        var start = new CompletableFuture<Void>();
        var first = start.thenApplyAsync(ignored -> commands.createIdempotently(merchant, key, command(store)));
        var second = start.thenApplyAsync(ignored -> commands.createIdempotently(merchant, key, command(store)));
        start.complete(null);

        var winner = first.get(10, TimeUnit.SECONDS);
        assertThat(second.get(10, TimeUnit.SECONDS).orderId()).isEqualTo(winner.orderId());

        long otherMerchant = merchant("B");
        var other = commands.createIdempotently(otherMerchant, key, command(store(otherMerchant)));
        assertThat(other.orderId()).isNotEqualTo(winner.orderId());
        assertThat(other.merchantId()).isEqualTo(otherMerchant);
        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isEqualTo(2L);
    }

    @Test
    void rolledBackCreationDoesNotConsumeRequestId() {
        long merchant = merchant("A"), store = store(merchant);
        UUID key = UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            commands.createIdempotently(merchant, key, command(store));
            tx.setRollbackOnly();
        });

        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isZero();
        var changed = new CreateTenantOrderCommand(store, command(store).customerId(), BigDecimal.TEN, "KRW");
        assertThat(commands.createIdempotently(merchant, key, changed).totalAmount()).isEqualByComparingTo("10.00");
    }

    @Test
    void lineOrderUsesCatalogPricesAndReplaysOriginalSnapshotsWhenOffersChange() {
        long merchant = merchant("A"), store = store(merchant);
        long first = catalog.registerSku(merchant, catalog.registerProduct(merchant, "Product SKU-A"),
                "SKU-A", new BigDecimal("10.20"), "KRW", java.util.Map.of("size", "M"));
        long second = sku(merchant, "SKU-B", "4.00", "KRW");
        assertThat(stock.open(merchant, store, first, 3L)).isTrue();
        assertThat(stock.open(merchant, store, second, 2L)).isTrue();
        UUID key = UUID.randomUUID();
        var order = commands.createLineOrder(merchant, key,
                lineCommand(store, new Item(second, 2), new Item(first, 1), new Item(first, 2)));

        assertThat(order.order().totalAmount()).isEqualByComparingTo("38.60");
        assertThat(order.order().currency()).isEqualTo("KRW");
        assertThat(order.lines()).hasSize(2);
        assertThat(order.lines().getFirst().skuId()).isEqualTo(first);
        assertThat(order.lines().getFirst().quantity()).isEqualTo(3);
        assertThat(order.lines().getFirst().unitPrice()).isEqualByComparingTo("10.20");
        assertThat(order.lines().getFirst().productName()).isEqualTo("Product SKU-A");
        assertThat(jdbc.queryForObject("select count(*) from tenant_order_lines", Long.class)).isEqualTo(2L);

        catalog.updateSkuOffer(merchant, first, new BigDecimal("99.00"), "USD", false, 0);
        assertThat(commands.createLineOrder(merchant, key, lineCommand(store, new Item(first, 3), new Item(second, 2))))
                .isEqualTo(order);
        assertThat(catalog.skuOptions(merchant, first)).containsEntry("size", "M");
        assertThat(stock.find(merchant, store, first)).contains(new StockBalance(3, 3));
        assertThat(stock.find(merchant, store, second)).contains(new StockBalance(2, 2));
        assertError(() -> commands.createLineOrder(merchant, key, lineCommand(store, new Item(first, 2))),
                ErrorCode.ORDER_CREATION_REQUEST_CONFLICT);
        assertThatThrownBy(() -> jdbc.update("""
                update tenant_order_lines set quantity = 9 where merchant_id = ? and order_id = ?
                """, merchant, order.order().orderId())).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isZero();
    }

    @Test
    void rejectsUsingOneRequestKeyAcrossHeaderAndLineOrdersInBothDirections() {
        long merchant = merchant("A"), store = store(merchant);
        long sku = sku(merchant, "SKU-1", "10.25", "KRW");
        assertThat(stock.open(merchant, store, sku, 1L)).isTrue();
        UUID headerKey = UUID.randomUUID();
        UUID lineKey = UUID.randomUUID();
        commands.createIdempotently(merchant, headerKey, command(store));
        commands.createLineOrder(merchant, lineKey, lineCommand(store, new Item(sku, 1)));

        assertError(() -> commands.createLineOrder(merchant, headerKey, lineCommand(store, new Item(sku, 1))),
                ErrorCode.ORDER_CREATION_REQUEST_CONFLICT);
        assertError(() -> commands.createIdempotently(merchant, lineKey, command(store)),
                ErrorCode.ORDER_CREATION_REQUEST_CONFLICT);
        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isEqualTo(2L);
    }

    @Test
    void concurrentLineOrdersReplayOneResultAndRollbackDoesNotConsumeTheKey() throws Exception {
        long merchant = merchant("A"), store = store(merchant);
        long sku = sku(merchant, "SKU-1", "2.50", "KRW");
        assertThat(stock.open(merchant, store, sku, 2L)).isTrue();
        UUID key = UUID.randomUUID();
        var command = lineCommand(store, new Item(sku, 2));
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            commands.createLineOrder(merchant, key, command);
            tx.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from tenant_order_lines", Long.class)).isZero();
        assertThat(stock.find(merchant, store, sku)).contains(new StockBalance(2, 0));

        var start = new CompletableFuture<Void>();
        var first = start.thenApplyAsync(ignored -> commands.createLineOrder(merchant, key, command));
        var second = start.thenApplyAsync(ignored -> commands.createLineOrder(merchant, key, command));
        start.complete(null);

        assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(first.get(10, TimeUnit.SECONDS));
        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from tenant_order_lines", Long.class)).isOne();
        assertThat(stock.find(merchant, store, sku)).contains(new StockBalance(2, 2));
    }

    @Test
    void rejectsForeignSkuMixedCurrencyAndOverflowWithoutWritingOrders() {
        long merchant = merchant("A"), store = store(merchant);
        long other = merchant("B");
        long own = sku(merchant, "SKU-A", "5.00", "KRW");
        long foreign = sku(other, "SKU-B", "5.00", "KRW");
        long differentCurrency = sku(merchant, "SKU-C", "5.00", "USD");
        long expensive = sku(merchant, "SKU-D", "9999999999999999.99", "KRW");
        UUID key = UUID.randomUUID();

        assertError(() -> commands.createLineOrder(merchant, key, lineCommand(store, new Item(foreign, 1))),
                ErrorCode.BAD_REQUEST);
        assertThatThrownBy(() -> commands.createLineOrder(merchant, key,
                lineCommand(store, new Item(own, 1), new Item(differentCurrency, 1))))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Order lines must share one currency.");
        assertThatThrownBy(() -> commands.createLineOrder(merchant, key,
                lineCommand(store, new Item(own, Integer.MAX_VALUE), new Item(own, 1))))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Order line quantity overflow.");
        assertThatThrownBy(() -> commands.createLineOrder(merchant, key, lineCommand(store, new Item(expensive, 2))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("numeric(18,2)");
        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from tenant_order_lines", Long.class)).isZero();
    }

    @Test
    void reservedLineOrdersCanEnterPaymentAndCancellationStillReleasesStock() {
        long merchant = merchant("A"), store = store(merchant);
        long sku = sku(merchant, "SKU-A", "5.00", "KRW");
        assertThat(stock.open(merchant, store, sku, 2L)).isTrue();
        UUID key = UUID.randomUUID();
        var command = lineCommand(store, new Item(sku, 2));
        long orderId = commands.createLineOrder(merchant, key, command).order().orderId();

        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            assertThat(paymentClaim.claimPayment(merchant, orderId).status()).isEqualTo("PAYMENT_PENDING");
            assertThat(stock.find(merchant, store, sku)).contains(new StockBalance(2, 2));
            tx.setRollbackOnly();
        });
        assertThat(commands.createLineOrder(merchant, key, command).order().status()).isEqualTo("CREATED");

        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            assertThat(commands.cancelCreated(merchant, orderId).status()).isEqualTo("CANCELLED");
            assertThat(stock.find(merchant, store, sku)).contains(new StockBalance(2, 0));
            tx.setRollbackOnly();
        });
        assertThat(stock.find(merchant, store, sku)).contains(new StockBalance(2, 2));
        assertThat(commands.createLineOrder(merchant, key, command).order().status()).isEqualTo("CREATED");
        jdbc.update("update stores set status = 'INACTIVE' where id = ?", store);

        assertThat(reservations.find(merchant, orderId)).containsExactly(
                new ReservationQuery.Item(Long.toString(store), Long.toString(sku), 2, "RESERVED"));
        assertThat(inventoryOverview.current(merchant).reservedUnits()).isEqualTo("2");
        assertThat(commands.cancelCreated(merchant, orderId).status()).isEqualTo("CANCELLED");
        assertThat(commands.cancelCreated(merchant, orderId).status()).isEqualTo("CANCELLED");
        assertThat(reservations.find(merchant, orderId)).containsExactly(
                new ReservationQuery.Item(Long.toString(store), Long.toString(sku), 2, "RELEASED"));
        assertThat(inventoryOverview.current(merchant).reservedUnits()).isEqualTo("0");
        assertThat(reservations.find(merchant + 1, orderId)).isEmpty();
        assertThat(jdbc.queryForObject("""
                select reserved from inventory_stock_balances where merchant_id = ? and store_id = ? and sku_id = ?
                """, Long.class, merchant, store, sku)).isZero();
        assertThat(commands.createLineOrder(merchant, key, command).order().status()).isEqualTo("CANCELLED");
    }

    @Test
    void stockShortageRollsBackTheOrderAndAnyEarlierSkuReservation() {
        long merchant = merchant("A"), store = store(merchant);
        long first = sku(merchant, "SKU-1", "5.00", "KRW");
        long second = sku(merchant, "SKU-2", "6.00", "KRW");
        assertThat(stock.open(merchant, store, first, 5L)).isTrue();
        UUID key = UUID.randomUUID();
        var command = lineCommand(store, new Item(second, 2), new Item(first, 2));

        assertError(() -> commands.createLineOrder(merchant, key, command), ErrorCode.INSUFFICIENT_STOCK);
        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from tenant_order_lines", Long.class)).isZero();
        assertThat(stock.find(merchant, store, first)).contains(new StockBalance(5, 0));
        assertThat(stock.find(merchant, store, second)).isEmpty();

        assertThat(stock.open(merchant, store, second, 2L)).isTrue();
        assertThat(commands.createLineOrder(merchant, key, command).lines()).hasSize(2);
        assertThat(stock.find(merchant, store, first)).contains(new StockBalance(5, 2));
        assertThat(stock.find(merchant, store, second)).contains(new StockBalance(2, 2));
    }

    @Test
    void historicalLineOrderReplaysAndCancelsWithoutInventingReservation() {
        long merchant = merchant("A"), store = store(merchant);
        long sku = sku(merchant, "SKU-1", "5.00", "KRW");
        UUID key = UUID.randomUUID();
        long orderId = new TransactionTemplate(transactionManager).execute(tx -> {
            long id = orderWrites.insertIfAbsent(merchant, key,
                    new CreateTenantOrderCommand(store, "test-customer", new BigDecimal("10.00"), "KRW"),
                    "Asia/Seoul", "MANUAL_REVIEW").orElseThrow();
            orderWrites.insertLine(merchant, id,
                    new LineSnapshot(sku, "SKU-1", "Product SKU-1", 2, new BigDecimal("5.00"), "KRW"));
            return id;
        });
        var command = lineCommand(store, new Item(sku, 2));

        assertThat(commands.createLineOrder(merchant, key, command).order().orderId()).isEqualTo(orderId);
        assertError(() -> new TransactionTemplate(transactionManager).executeWithoutResult(
                tx -> paymentClaim.claimPayment(merchant, orderId)), ErrorCode.INVALID_ORDER_STATE);
        assertThat(commands.cancelCreated(merchant, orderId).status()).isEqualTo("CANCELLED");
        assertThat(commands.createLineOrder(merchant, key, command).order().status()).isEqualTo("CANCELLED");
        assertThat(stock.find(merchant, store, sku)).isEmpty();
    }

    @Test
    void unavailableStoreDoesNotCreateAnOrder() {
        long first = merchant("A"), second = merchant("B");
        long store = store(first);
        assertError(() -> commands.create(second, command(store)), ErrorCode.STORE_NOT_FOUND);
        assertError(() -> commands.create(first, command(Long.MAX_VALUE)), ErrorCode.STORE_NOT_FOUND);
        jdbc.update("update stores set status = 'INACTIVE' where id = ?", store);
        assertError(() -> commands.create(first, command(store)), ErrorCode.STORE_NOT_FOUND);
        jdbc.update("update stores set status = 'ACTIVE' where id = ?", store);
        jdbc.update("update merchants set status = 'SUSPENDED' where id = ?", first);
        assertError(() -> commands.create(first, command(store)), ErrorCode.STORE_NOT_FOUND);
        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isZero();
    }

    @Test
    void orderCreationSharesTransactionAndLocksActiveMerchantAndStoreUntilCommit() {
        long merchant = merchant("A"), store = store(merchant);
        var outer = new TransactionTemplate(transactionManager);
        var concurrent = new TransactionTemplate(transactionManager);
        concurrent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        outer.executeWithoutResult(tx -> {
            commands.create(merchant, command(store));
            assertThatThrownBy(() -> concurrent.executeWithoutResult(ignored -> {
                jdbc.execute("set local lock_timeout = '250ms'");
                jdbc.update("update merchants set status = 'SUSPENDED' where id = ?", merchant);
            })).rootCause().isInstanceOfSatisfying(SQLException.class,
                    exception -> assertThat(exception.getSQLState()).isEqualTo("55P03"));
            assertThatThrownBy(() -> concurrent.executeWithoutResult(ignored -> {
                jdbc.execute("set local lock_timeout = '250ms'");
                jdbc.update("update stores set status = 'INACTIVE' where id = ?", store);
            })).rootCause().isInstanceOfSatisfying(SQLException.class,
                    exception -> assertThat(exception.getSQLState()).isEqualTo("55P03"));
            tx.setRollbackOnly();
        });

        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isZero();
        assertThat(jdbc.update("update stores set status = 'INACTIVE' where id = ?", store)).isOne();
    }

    @Test
    void cancellationIsScopedAndReplayDoesNotRewriteTheRow() {
        long first = merchant("A"), second = merchant("B");
        long order = commands.create(first, command(store(first))).orderId();
        long legacy = insertWithoutSnapshot(jdbc, "LEGACY", null);
        assertError(() -> commands.cancelCreated(second, order), ErrorCode.ORDER_NOT_FOUND);
        assertError(() -> commands.cancelCreated(first, legacy), ErrorCode.ORDER_NOT_FOUND);
        assertError(() -> commands.cancelCreated(first, Long.MAX_VALUE), ErrorCode.ORDER_NOT_FOUND);
        assertThat(commands.cancelCreated(first, order).status()).isEqualTo("CANCELLED");
        var cancelled = jdbc.queryForMap("select * from orders where id = ?", order);
        assertThat(commands.cancelCreated(first, order).status()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForMap("select * from orders where id = ?", order)).isEqualTo(cancelled);
    }

    @Test
    void doesNotCancelOrderAfterPaymentStarts() {
        long owner = merchant("A");
        long order = commands.create(owner, command(store(owner))).orderId();
        jdbc.update("update orders set status = 'PAYMENT_PENDING' where id = ?", order);
        assertError(() -> commands.cancelCreated(owner, order), ErrorCode.INVALID_ORDER_STATE);
        assertThat(jdbc.queryForObject("select status from orders where id = ?", String.class, order))
                .isEqualTo("PAYMENT_PENDING");
    }

    @Test
    void databaseRejectsMissingCrossOwnerAndModifiedSnapshots() {
        long first = merchant("A"), second = merchant("B");
        long ownStore = store(first), foreignStore = store(second);
        assertThatThrownBy(() -> insertWithoutSnapshot(jdbc, "TENANT", first))
                .isInstanceOf(DataIntegrityViolationException.class).rootCause()
                .hasMessageContaining("ck_orders_store_snapshot");
        assertThatThrownBy(() -> jdbc.update("""
                insert into orders (ownership_mode, merchant_id, store_id, store_timezone,
                    store_recovery_policy, customer_id, total_amount, currency, status, created_at, updated_at)
                values ('TENANT', ?, ?, 'UTC', 'MANUAL_REVIEW', 'fixture', 10, 'KRW', 'CREATED', now(), now())
                """, first, foreignStore)).isInstanceOf(DataIntegrityViolationException.class).rootCause()
                .hasMessageContaining("fk_orders_owner_store");
        long order = commands.create(first, command(ownStore)).orderId();
        assertThatThrownBy(() -> jdbc.update("""
                insert into orders (ownership_mode, store_id, store_timezone, store_recovery_policy,
                    customer_id, total_amount, currency, status, created_at, updated_at)
                values ('LEGACY', ?, 'UTC', 'MANUAL_REVIEW', 'fixture', 10, 'KRW', 'CREATED', now(), now())
                """, ownStore)).isInstanceOf(DataIntegrityViolationException.class).rootCause()
                .hasMessageContaining("ck_orders_store_snapshot");
        assertThatThrownBy(() -> jdbc.update("update orders set store_timezone = 'UTC' where id = ?", order))
                .isInstanceOf(DataIntegrityViolationException.class).rootCause()
                .hasMessageContaining("Order store snapshot is immutable");
    }

    @Test
    void v9UpgradePreservesExistingTenantAndLegacyRowsWithoutInventingSnapshots() {
        String schema = "store_snapshot_" + UUID.randomUUID().toString().replace("-", "");
        var source = new DriverManagerDataSource(POSTGRESQL_CONTAINER.getJdbcUrl()
                + (POSTGRESQL_CONTAINER.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=" + schema,
                POSTGRESQL_CONTAINER.getUsername(), POSTGRESQL_CONTAINER.getPassword());
        var isolated = new JdbcTemplate(source);
        try {
            Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
                    .target("9").load().migrate();
            long owner = isolated.queryForObject("""
                    insert into merchants (code, name, status, timezone, default_recovery_policy, created_at, updated_at)
                    values ('A', 'Fixture', 'ACTIVE', 'UTC', 'MANUAL_REVIEW', now(), now()) returning id
                    """, Long.class);
            long historical = insertWithoutSnapshot(isolated, "TENANT", owner);
            insertWithoutSnapshot(isolated, "LEGACY", null);
            var before = isolated.queryForList("select to_jsonb(o)::text from orders o order by id", String.class);

            Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).load().migrate();

            assertThat(isolated.queryForList("""
                    select (to_jsonb(o) - 'store_id' - 'store_timezone' - 'store_recovery_policy'
                        - 'creation_request_id' - 'recovery_policy_version')::text
                    from orders o order by id
                    """, String.class)).isEqualTo(before);
            assertThat(isolated.queryForObject("""
                    select count(*) from orders where creation_request_id is not null or recovery_policy_version is not null
                    """, Long.class)).isZero();
            assertThat(isolated.queryForObject("select store_id from orders where id = ?", Long.class, historical))
                    .isNull();
            assertThatThrownBy(() -> insertWithoutSnapshot(isolated, "TENANT", owner))
                    .isInstanceOf(DataIntegrityViolationException.class).rootCause()
                    .hasMessageContaining("ck_orders_store_snapshot");
            assertThatThrownBy(() -> isolated.update("update orders set status = 'CANCELLED' where id = ?", historical))
                    .isInstanceOf(DataIntegrityViolationException.class).rootCause()
                    .hasMessageContaining("ck_orders_store_snapshot");
            assertThat(insertWithoutSnapshot(isolated, "LEGACY", null)).isPositive();
        } finally {
            jdbc.execute("drop schema if exists " + schema + " cascade");
        }
    }

    private long insertWithoutSnapshot(JdbcTemplate db, String mode, Long merchant) {
        return db.queryForObject("""
                insert into orders (ownership_mode, merchant_id, customer_id, total_amount, currency,
                    status, created_at, updated_at)
                values (?, ?, 'fixture', 10, 'KRW', 'CREATED', now(), now()) returning id
                """, Long.class, mode, merchant);
    }

    private void assertError(Runnable action, ErrorCode error) {
        assertThatThrownBy(action::run).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(error);
    }

    private long merchant(String code) {
        return merchants.registerMerchant(new MerchantRegistrationCommand(code, code, "Asia/Seoul")).id();
    }

    private long store(long merchant) {
        return merchants.registerStore(new StoreRegistrationCommand(merchant, "STORE", "Store")).id();
    }

    private long sku(long merchant, String code, String price, String currency) {
        long product = catalog.registerProduct(merchant, "Product " + code);
        return catalog.registerSku(merchant, product, code, new BigDecimal(price), currency);
    }

    private CreateTenantLineOrderCommand lineCommand(long store, Item... items) {
        return new CreateTenantLineOrderCommand(store, "test-customer", List.of(items));
    }

    private CreateTenantOrderCommand command(long store) {
        return new CreateTenantOrderCommand(store, "test-customer", new BigDecimal("10.25"), "KRW");
    }
}
