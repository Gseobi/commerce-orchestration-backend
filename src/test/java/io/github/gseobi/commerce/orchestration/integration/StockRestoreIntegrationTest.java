package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
class StockRestoreIntegrationTest {

    // No application context, consumer or delivery scheduler runs against either database.
    @Container
    private static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:16-alpine")).withDatabaseName("stock_source");

    @ParameterizedTest
    @ValueSource(strings = {"29", "30", "32", "33", "34", "35", "36", "40", "44", "46"})
    void restoresSeparateDatabaseAndPreservesDeliveryState(String version) throws Exception {
        int trials = "46".equals(version) ? 3 : 1;
        for (int trial = 1; trial <= trials; trial++) {
            rehearse(version, trial);
        }
    }

    private static void rehearse(String version, int trial) throws Exception {
        boolean shipping = Integer.parseInt(version) >= 32;
        boolean cancelled = Integer.parseInt(version) >= 33;
        boolean redispatch = "46".equals(version);
        boolean measureLoad = "44".equals(version);
        String sourceName = "source_v" + version + "_" + trial;
        String targetName = "restored_v" + version + "_" + trial;
        run("createdb", "-U", DB.getUsername(), sourceName);
        var source = database(sourceName);
        Flyway.configure().dataSource(source).target("29").load().migrate();
        var original = new JdbcTemplate(source);
        seed(original);
        if (!"29".equals(version)) {
            Flyway.configure().dataSource(source).target(redispatch ? "45" : version).load().migrate();
            assertThat(original.queryForObject("select options::text from catalog_skus", String.class)).isEqualTo("{}");
            original.update("""
                    insert into catalog_skus(id,merchant_id,product_id,sku_code,unit_price,currency,options)
                    values(2,1,1,'SKU-2',10,'KRW','{"size":"M","color":"blue"}')
                    """);
        }
        if (shipping) {
            original.update("insert into stock_webhook_review_acknowledgments(movement_id, actor_id) values(1,'ops')");
            original.update("update orders set status = 'PAID'");
            original.update("update inventory_stock_balances set on_hand = 3, reserved = 0");
            original.update("update inventory_reservation_batches set status = 'COMMITTED'");
            original.update("""
                    insert into inventory_stock_movements(merchant_id,order_id,sku_id,quantity,movement_kind)
                    values(1,1,1,2,'COMMITTED')
                    """);
            original.update("""
                    insert into tenant_shipments(merchant_id,order_id,store_id,request_id,prepared_by)
                    values(1,1,1,gen_random_uuid(),'ops')
                    """);
            original.update("insert into tenant_parcels(merchant_id,order_id,shipment_id) values(1,1,1)");
            if (redispatch) {
                verifyIncompleteHistoryRejected(source, original);
            }
            original.update("insert into tenant_parcel_lines values(1,1,1,1,2)");
        }
        if (Integer.parseInt(version) >= 40) {
            original.update("""
                    insert into tenant_shipment_addresses
                        (merchant_id, order_id, shipment_id, address_version, key_ref, nonce, ciphertext)
                    values (1,1,1,1,gen_random_uuid(),decode(repeat('01',12),'hex'),decode(repeat('02',48),'hex'))
                    """);
            original.update("""
                    insert into tenant_shipment_address_audit
                        (merchant_id, order_id, shipment_id, address_version, actor_id, action)
                    values (1,1,1,1,'fixture','STORED'), (1,1,1,1,'fixture','OPEN_REQUESTED')
                    """);
            original.update("""
                    insert into tenant_consumer_failures(topic, partition_id, record_offset, failure_type)
                    values ('fixture',0,1,'Synthetic'), ('fixture',0,2,'Synthetic')
                    """);
            original.update("""
                    insert into tenant_consumer_failure_reviews(topic, partition_id, record_offset, outcome, evidence_ref)
                    values ('fixture',0,1,'ALREADY_APPLIED',gen_random_uuid())
                    """);
        }
        if (cancelled) {
            String cancel = """
                    update tenant_shipments set status = 'CANCELLED', cancelled_by = 'operator',
                        cancellation_id = gen_random_uuid(), cancelled_at = statement_timestamp()
                    """;
            if (Integer.parseInt(version) >= 34) {
                assertThatThrownBy(() -> original.update(cancel + ", prepared_by = 'replacement'"))
                        .isInstanceOf(DataIntegrityViolationException.class);
                assertThatThrownBy(() -> original.update("update tenant_shipments set request_id = gen_random_uuid()"))
                        .isInstanceOf(DataIntegrityViolationException.class);
            }
            assertThat(original.update(cancel)).isOne();
        }
        if (Integer.parseInt(version) >= 35) {
            assertThat(original.update("""
                    update catalog_skus set offer_version = offer_version + 1, unit_price = 19.25, sellable = false
                    where merchant_id = 1 and id = 1 and offer_version = 0
                    """)).isOne();
        }
        if (Integer.parseInt(version) >= 36) {
            original.update("""
                    insert into tenant_recovery_policies(merchant_id, version, max_retries, created_by)
                    values(1,1,2,'ops'), (1,2,0,'ops')
                    """);
            original.update("""
                    insert into orders(id,customer_id,total_amount,currency,status,created_at,updated_at,ownership_mode,
                        merchant_id,store_id,store_timezone,store_recovery_policy,recovery_policy_version)
                    values(2,'versioned',20,'KRW','CREATED',now(),now(),'TENANT',1,1,'UTC','MANUAL_REVIEW',1)
                    """);
            original.update("""
                    insert into tenant_recovery_decisions(merchant_id,order_id,policy_version,failure,
                        retries_used,replay_safe,action,reason,actor_id)
                    values(1,2,1,'PAYMENT_UNCERTAIN',0,false,'HOLD','PAYMENT_EVIDENCE_REQUIRED','ops')
                    """);
        }
        boolean dashboard = Integer.parseInt(version) >= 44;
        if (dashboard) {
            seedV44Recovery(original);
        }
        long cutoverMillis = 0;
        if (redispatch) {
            // Migrate a populated V45 database so V46 must preserve the original cancellation and audit.
            assertThat(original.update("""
                    insert into legacy_payment_reviews(request_id, order_id, state_since, review_reason,
                        total_amount, currency, operator_id, evidence_id, finding)
                    select gen_random_uuid(), order_id, state_since, review_reason,
                        total_amount, currency, gen_random_uuid(), gen_random_uuid(), 'INCONCLUSIVE'
                    from legacy_payment_review_candidates where order_id = 3
                    """)).isOne();
            long paused = System.nanoTime();
            Flyway.configure().dataSource(source).target(version).load().migrate();
            seedRedispatch(original);
            cutoverMillis = elapsedMillis(paused);
        }
        long recoveryStart = System.nanoTime();
        var baseline = restore(sourceName, targetName, measureLoad);
        var restored = new JdbcTemplate(database(targetName));
        assertThat(restored.queryForObject("""
                select version from flyway_schema_history where success order by installed_rank desc limit 1
                """, String.class)).isEqualTo(version);
        var tables = new java.util.ArrayList<>(List.of("merchants", "stores", "catalog_products", "catalog_skus", "orders",
                "tenant_order_lines", "inventory_stock_balances", "inventory_reservation_batches",
                "inventory_reservation_items", "inventory_stock_movements", "inventory_shortage_thresholds",
                "inventory_shortage_events", "outbox_events", "stock_shortage_notification_inbox"));
        if (shipping) {
            tables.addAll(List.of("stock_webhook_review_acknowledgments", "tenant_shipments",
                    "tenant_parcels", "tenant_parcel_lines"));
            assertThatThrownBy(() -> restored.update("delete from stock_webhook_review_acknowledgments"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> restored.update("update tenant_parcel_lines set quantity = 3"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        if (cancelled) {
            assertThatThrownBy(() -> restored.update("update tenant_shipments set cancelled_by = 'replacement'"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        if (Integer.parseInt(version) >= 34) {
            assertThatThrownBy(() -> restored.update("delete from tenant_parcel_lines"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> restored.update("update tenant_parcels set shipment_id = shipment_id"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        if (Integer.parseInt(version) >= 35) {
            assertThat(restored.update("update catalog_skus set unit_price = 1 where id = 1 and offer_version = 0"))
                    .isZero();
            assertThatThrownBy(() -> restored.update("update catalog_skus set offer_version = -1 where id = 1"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        if (Integer.parseInt(version) >= 36) {
            tables.addAll(List.of("tenant_recovery_policies", "tenant_recovery_decisions"));
            assertThat(restored.queryForList("select coalesce(recovery_policy_version,0) from orders where merchant_id = 1 order by id",
                    Long.class)).containsExactly(0L, 1L);
            for (String mutation : List.of("update orders set recovery_policy_version = 2 where id = 2",
                    "update tenant_recovery_policies set max_retries = 9", "delete from tenant_recovery_decisions")) {
                assertThatThrownBy(() -> restored.update(mutation))
                        .isInstanceOf(DataIntegrityViolationException.class);
            }
        }
        if (Integer.parseInt(version) >= 40) {
            tables.addAll(List.of("tenant_consumer_failures", "tenant_consumer_failure_reviews",
                    "tenant_shipment_addresses", "tenant_shipment_address_audit"));
            assertThat(restored.queryForList("select record_offset from pending_consumer_failures", Long.class))
                    .containsExactly(2L);
            for (String mutation : List.of("delete from tenant_consumer_failure_reviews",
                    "delete from tenant_shipment_address_audit",
                    "update tenant_shipment_addresses set address_version = 9",
                    """
                    insert into tenant_shipment_addresses
                    select merchant_id, order_id, shipment_id, 2, gen_random_uuid(), nonce, ciphertext, now()
                    from tenant_shipment_addresses
                    """)) {
                assertThatThrownBy(() -> restored.update(mutation)).isInstanceOf(DataIntegrityViolationException.class);
            }
        }
        if (dashboard) {
            tables.addAll(List.of("payments", "merchant_provider_credential_references",
                    "tenant_payment_approval_requests", "tenant_toss_confirmation_claims", "inventory_manual_adjustments"));
            verifyV44Recovery(restored);
        }
        if (redispatch) {
            tables.add("legacy_payment_reviews");
            verifyRedispatch(restored);
        }
        for (String table : tables) {
            String sql = "select row_to_json(t)::text from " + table + " t order by 1";
            var rows = original.queryForList(sql, String.class);
            boolean twoRows = List.of("tenant_consumer_failures", "tenant_shipment_address_audit").contains(table)
                    || (Integer.parseInt(version) >= 36 && List.of("orders", "tenant_recovery_policies").contains(table))
                    || (redispatch && List.of("tenant_shipments", "tenant_parcels", "tenant_parcel_lines").contains(table))
                    || (table.equals("catalog_skus") && !version.equals("29"))
                    || (table.equals("inventory_stock_movements") && shipping);
            int expected = twoRows ? 2 : 1;
            if (dashboard && (table.equals("orders") || table.equals("payments"))) {
                expected = 3;
            }
            assertThat(rows).as(table).hasSize(expected);
            assertThat(restored.queryForList(sql, String.class)).as(table).isEqualTo(rows);
        }
        if (!"29".equals(version)) {
            assertThatThrownBy(() -> restored.update("update catalog_skus set options = '{}' where id = 2"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> restored.update("""
                    insert into catalog_skus(id,merchant_id,product_id,sku_code,unit_price,currency,options)
                    values(3,1,1,'SKU-3',10,'KRW','{"color":"blue","size":"M"}')
                    """)).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> restored.update(
                "insert into stock_shortage_notification_inbox(movement_id) values (99999)"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> restored.update("delete from inventory_shortage_events"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(restored.queryForObject("select status from stock_shortage_notification_inbox", String.class))
                .isEqualTo("REVIEW");
        System.out.printf("V%s pg_restore_ms=%d verified_tables=%d%n", version, baseline.restoreMillis(), tables.size());
        if (redispatch) {
            // Only mutate the isolated restore after comparing every pre-backup row.
            assertThat(restored.update("""
                    update tenant_shipments set status = 'CANCELLED', cancelled_by = 'recovery-probe',
                        cancelled_at = statement_timestamp(), cancellation_id = gen_random_uuid()
                    where previous_shipment_id = 1 and status = 'PREPARED'
                    """)).isOne();
            long recoveryMillis = elapsedMillis(recoveryStart);
            System.out.printf(java.util.Locale.ROOT, "RECOVERY_V46 %d %d %d %d %d%n",
                    trial, cutoverMillis, baseline.dumpMillis(), baseline.restoreMillis(), recoveryMillis);
        }
        if (measureLoad) {
            compareQueueLoads(original, sourceName, baseline);
        }
    }

    private static long elapsedMillis(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private static void verifyIncompleteHistoryRejected(DriverManagerDataSource source, JdbcTemplate db) {
        var migration = Flyway.configure().dataSource(source).target("46").load();
        assertThatThrownBy(migration::migrate).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("Incomplete shipment history");
        assertThat(db.queryForObject("""
                select version from flyway_schema_history order by installed_rank desc limit 1
                """, String.class)).isEqualTo("45");
        assertThat(db.queryForObject("""
                select count(*) from information_schema.columns
                where table_schema = 'public' and table_name = 'tenant_shipments'
                    and column_name = 'previous_shipment_id'
                """, Integer.class)).isZero();
    }

    private static void seedRedispatch(JdbcTemplate db) {
        long shipment = db.queryForObject("""
                insert into tenant_shipments(merchant_id, order_id, store_id, request_id, prepared_by,
                    previous_shipment_id, redispatch_reason, evidence_id, evidence_valid_until)
                values (1,1,1,gen_random_uuid(),'ops',1,'REPLACEMENT',gen_random_uuid(),now() + interval '5 minutes')
                returning id
                """, Long.class);
        long parcel = db.queryForObject("""
                insert into tenant_parcels(merchant_id, order_id, shipment_id) values(1,1,?) returning id
                """, Long.class, shipment);
        db.update("insert into tenant_parcel_lines values(1,1,?,1,2)", parcel);
    }

    private static void verifyRedispatch(JdbcTemplate db) {
        assertThat(db.queryForObject("""
                select count(*) from tenant_shipments successor
                join tenant_shipments cancelled on cancelled.id = successor.previous_shipment_id
                where successor.status = 'PREPARED' and cancelled.status = 'CANCELLED'
                """, Long.class)).isOne();
        assertThatThrownBy(() -> db.update("""
                update tenant_shipments set status = 'CANCELLED', cancelled_by = 'operator',
                    cancelled_at = now(), cancellation_id = gen_random_uuid(), redispatch_reason = 'tampered'
                where previous_shipment_id is not null
                """)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("delete from legacy_payment_reviews"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static void compareQueueLoads(JdbcTemplate original, String sourceName, Sample baseline) throws Exception {
        // Reuse the migrated V44 source. Only the pending failure backlog grows.
        int extraRows = 10_000;
        assertThat(original.update("""
                insert into tenant_consumer_failures(topic, partition_id, record_offset, failure_type)
                select 'restore-load', 0, n, 'Synthetic' from generate_series(1, ?) as series(n)
                """, extraRows)).isEqualTo(extraRows);
        String target = "restored_v44_backlog";
        var loaded = restore(sourceName, target, true);
        var restored = new JdbcTemplate(database(target));
        String pending = """
                select record_offset from pending_consumer_failures
                where topic = 'restore-load' and partition_id = 0 order by record_offset
                """;
        var expected = original.queryForList(pending, Long.class);
        assertThat(expected).hasSize(extraRows);
        assertThat(restored.queryForList(pending, Long.class)).isEqualTo(expected);
        assertThat(restored.queryForObject("select count(*) from pending_consumer_failures", Long.class))
                .isEqualTo(extraRows + 1L);
        verifyV44Recovery(restored);

        baseline.report(1);
        loaded.report(extraRows + 1);
    }

    private record Sample(long bytes, long dumpMillis, long restoreMillis, long transmitted) {
        void report(int pending) {
            System.out.printf(java.util.Locale.ROOT, "RESTORE_V44 %d %d %d %d %d%n",
                    pending, bytes, dumpMillis, restoreMillis, transmitted);
        }
    }

    private static Sample restore(String source, String target, boolean measureNetwork) throws Exception {
        String dump = "/tmp/" + target + ".dump";
        long dumpStart = System.nanoTime();
        run("pg_dump", "-U", DB.getUsername(), "-Fc", "-f", dump, source);
        long dumpMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - dumpStart);
        run("createdb", "-U", DB.getUsername(), target);
        long before = measureNetwork ? transmittedBytes() : 0;
        long restoreStart = System.nanoTime();
        run("pg_restore", "-U", DB.getUsername(), "--exit-on-error", "--single-transaction", "-d", target, dump);
        long restoreMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - restoreStart);
        long transmitted = measureNetwork ? transmittedBytes() - before : 0;
        long bytes = measureNetwork ? Long.parseLong(run("stat", "-c", "%s", dump).trim()) : 0;
        if (measureNetwork) {
            assertThat(bytes).isPositive();
            assertThat(dumpMillis).isPositive();
            assertThat(restoreMillis).isPositive();
            assertThat(transmitted).isNotNegative();
        }
        return new Sample(bytes, dumpMillis, restoreMillis, transmitted);
    }

    // Container-wide TX includes background traffic. It cannot identify a provider or prove delivery.
    private static long transmittedBytes() throws Exception {
        String counter = """
                NR > 2 && $1 != "lo:" { total += $10; n++ }
                END { if (!n) exit 1; printf "%.0f", total }
                """;
        return Long.parseLong(run("awk", counter, "/proc/net/dev").trim());
    }

    private static void seedV44Recovery(JdbcTemplate db) {
        db.update("""
                insert into orders(id, customer_id, total_amount, currency, status, created_at, updated_at)
                values (3, 'legacy', 10, 'KRW', 'PAYMENT_PENDING', now(), now())
                """);
        db.update("""
                insert into payments(id, merchant_id, order_id, ownership_mode, amount, status, created_at, updated_at)
                values (1,1,1,'TENANT',20,'FAILED',now(),now()),
                       (2,1,1,'TENANT',20,'APPROVED',now(),now()),
                       (3,1,2,'TENANT',20,'READY',now(),now())
                """);
        // Database-only sentinel. No provider configuration, credentials or external calls.
        db.update("""
                insert into merchant_provider_credential_references
                    (reference, merchant_id, provider_code, environment, status)
                values (gen_random_uuid(),1,'restore-fixture','SANDBOX','DISABLED')
                """);
        db.update("""
                insert into tenant_payment_approval_requests
                    (payment_id,merchant_id,order_id,request_id,provider_code,environment,credential_reference,amount,currency)
                select 3,1,2,gen_random_uuid(),provider_code,environment,reference,20,'KRW'
                from merchant_provider_credential_references
                """);
        db.update("""
                insert into tenant_toss_confirmation_claims(request_id)
                select request_id from tenant_payment_approval_requests
                """);
        db.update("""
                insert into inventory_manual_adjustments
                    (merchant_id,store_id,sku_id,reference,actor_id,kind,quantity,previous,resulting)
                values (1,1,1,'IN-1','operator','IN',2,3,5)
                """);
        assertThat(db.update("update inventory_stock_balances set on_hand = 5 where on_hand = 3")).isOne();
    }

    private static void verifyV44Recovery(JdbcTemplate restored) {
        assertThat(restored.queryForList("""
                select request_key from legacy_payment_review_candidates where review_reason = 'APPROVAL_IN_FLIGHT'
                """, String.class)).containsExactly("ORDER-3-PAYMENT-APPROVE");
        assertThat(restored.update("""
                insert into tenant_toss_confirmation_claims(request_id)
                select request_id from tenant_payment_approval_requests where true on conflict do nothing
                """)).isZero();
        assertThat(restored.update("""
                insert into inventory_manual_adjustments
                    (merchant_id,store_id,sku_id,reference,actor_id,kind,quantity,previous,resulting)
                values (1,1,1,'IN-1','operator','IN',2,3,5)
                on conflict (merchant_id,store_id,sku_id,reference) do nothing
                """)).isZero();
        assertThat(restored.queryForObject("""
                select count(*) from inventory_manual_adjustments a
                join inventory_stock_balances b using (merchant_id,store_id,sku_id)
                where a.resulting = b.on_hand and b.on_hand = 5
                """, Long.class)).isOne();
        assertThat(restored.queryForList("""
                select coalesce(approved_amount, 0) from merchant_dashboard_order_facts
                where merchant_id = 1 order by 1
                """, Integer.class)).containsExactly(0, 20);
        assertThat(restored.queryForObject("""
                select to_regclass('idx_orders_tenant_dashboard_date') is not null
                """, Boolean.class)).isTrue();
    }

    private static DriverManagerDataSource database(String name) {
        return new DriverManagerDataSource(DB.getJdbcUrl().replace("/stock_source", "/" + name),
                DB.getUsername(), DB.getPassword());
    }

    private static String run(String... command) throws Exception {
        var result = DB.execInContainer(command);
        assertThat(result.getExitCode()).as("%s: %s", command[0], result.getStderr()).isZero();
        return result.getStdout();
    }

    private static void seed(JdbcTemplate isolated) {
        isolated.update("""
                insert into merchants(id,code,name,status,timezone,default_recovery_policy,created_at,updated_at)
                values(1,'FIXTURE','Shop','ACTIVE','UTC','MANUAL_REVIEW',now(),now())
                """);
        isolated.update("""
                insert into stores(id,merchant_id,code,name,status,timezone,recovery_policy,created_at,updated_at)
                values(1,1,'S1','Store','ACTIVE','UTC','MANUAL_REVIEW',now(),now())
                """);
        isolated.update("insert into catalog_products(id,merchant_id,name) values(1,1,'Shirt')");
        isolated.update("""
                insert into catalog_skus(id,merchant_id,product_id,sku_code,unit_price,currency)
                values(1,1,1,'SKU-1',10,'KRW')
                """);
        isolated.update("""
                insert into inventory_stock_balances(merchant_id,store_id,sku_id,on_hand,reserved) values(1,1,1,5,2)
                """);
        isolated.update("""
                insert into orders(id,customer_id,total_amount,currency,status,created_at,updated_at,ownership_mode,
                    merchant_id,store_id,store_timezone,store_recovery_policy)
                values(1,'fixture',20,'KRW','CREATED',now(),now(),'TENANT',1,1,'UTC','MANUAL_REVIEW')
                """);
        isolated.update("""
                insert into tenant_order_lines(merchant_id,order_id,sku_id,sku_code,product_name,quantity,unit_price,currency)
                values(1,1,1,'SKU-1','Shirt',2,10,'KRW')
                """);
        isolated.update("insert into inventory_reservation_batches(merchant_id,order_id,store_id) values(1,1,1)");
        isolated.update("""
                insert into inventory_reservation_items(merchant_id,order_id,store_id,sku_id,quantity) values(1,1,1,1,2)
                """);
        isolated.update("""
                insert into inventory_stock_movements(merchant_id,order_id,sku_id,quantity,movement_kind)
                values(1,1,1,2,'RESERVED')
                """);
        isolated.update("insert into inventory_shortage_thresholds values (1,1,1,3)");
        isolated.update("""
                insert into inventory_shortage_events
                    (movement_id,merchant_id,order_id,store_id,sku_id,threshold,available_before,available_after)
                select id,1,1,1,1,3,5,3 from inventory_stock_movements
                """);
        isolated.update("""
                insert into outbox_events(ownership_mode,merchant_id,order_id,topic,event_type,payload,status,
                    created_at,updated_at,published_at)
                values ('TENANT',1,1,'commerce.tenant.stock.shortage','TENANT_STOCK_SHORTAGE',
                    '{"movementId":1}', 'PUBLISHED',now(),now(),now())
                """);
        isolated.update("""
                insert into stock_shortage_notification_inbox(movement_id,status,attempts,failure_code,next_attempt_at)
                select movement_id,'REVIEW',1,'OUTCOME_UNKNOWN',null from inventory_shortage_events
                """);
    }
}
