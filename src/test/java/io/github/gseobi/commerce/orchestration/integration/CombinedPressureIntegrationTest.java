package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
class CombinedPressureIntegrationTest {
    @Container
    private static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container
    private static final KafkaContainer BROKER =
            new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.0"));

    private static final int WRITERS = 4;
    private static final int RECORDS = 100;
    private final ObjectMapper mapper = new ObjectMapper();

    @RepeatedTest(3)
    @Execution(ExecutionMode.SAME_THREAD)
    @Timeout(90)
    void databaseProgressesWhileProducerIsBlockedAndConsumerCatchesUp(RepetitionInfo trial) throws Exception {
        // Reuse only the infrastructure. Each trial starts at offset zero with a fresh pool and clients.
        var partition = new TopicPartition("combined-pressure-" + trial.getCurrentRepetition(), 0);
        String bootstrap = BROKER.getBootstrapServers();
        try (var admin = AdminClient.create(Map.of("bootstrap.servers", bootstrap))) {
            admin.createTopics(List.of(new NewTopic(partition.topic(), 1, (short) 1)))
                    .all().get(15, TimeUnit.SECONDS);
        }
        try (var pool = openPool();
             var producer = new KafkaProducer<String, String>(Map.of(
                     "bootstrap.servers", bootstrap, "acks", "all", "enable.idempotence", true,
                     "max.block.ms", 10000, "delivery.timeout.ms", 30000, "request.timeout.ms", 5000),
                     new StringSerializer(), new StringSerializer());
             var consumer = new KafkaConsumer<String, String>(Map.of(
                     "bootstrap.servers", bootstrap, "enable.auto.commit", false),
                     new StringDeserializer(), new StringDeserializer())) {
            try (var connection = pool.getConnection(); var sql = connection.createStatement()) {
                sql.execute("create table if not exists probe_writes (id integer primary key)");
                sql.execute("truncate table probe_writes");
            }
            // Initialize producer id and partition metadata before suspending this private broker.
            var warmup = producer.send(new ProducerRecord<>(partition.topic(), 0, "probe", "warmup"))
                    .get(15, TimeUnit.SECONDS);
            assertThat(warmup.offset()).isZero();
            consumer.assign(List.of(partition));
            consumer.seek(partition, 1L);
            var docker = DockerClientFactory.instance().client();
            var pending = new ArrayList<Future<RecordMetadata>>();
            var before = JvmSample.read();
            long pauseMicros;
            long dbMicros;
            int waiters;
            long restart;
            String id = BROKER.getContainerId();
            docker.pauseContainerCmd(id).exec();
            try {
                long pauseStart = System.nanoTime();
                long dbStart = System.nanoTime();
                try (var workers = Executors.newFixedThreadPool(WRITERS)) {
                    var writes = new ArrayList<Future<Integer>>();
                    try (var first = pool.getConnection(); var second = pool.getConnection()) {
                        for (int i = 0; i < WRITERS; i++) {
                            int writer = i;
                            writes.add(workers.submit(() -> insertRows(pool, writer)));
                        }
                        var stats = pool.getHikariPoolMXBean();
                        await().pollInterval(Duration.ofMillis(10)).atMost(Duration.ofSeconds(5))
                                .until(() -> stats.getThreadsAwaitingConnection() == WRITERS);
                        waiters = stats.getThreadsAwaitingConnection();
                        for (int i = 1; i <= RECORDS; i++) {
                            var payload = mapper.writeValueAsString(new TenantSettlementEvent(1, i));
                            pending.add(producer.send(new ProducerRecord<>(partition.topic(), 0, "probe", payload)));
                        }
                    }
                    int written = 0;
                    for (var write : writes) {
                        written += write.get(10, TimeUnit.SECONDS);
                    }
                    assertThat(written).isEqualTo(RECORDS);
                }
                dbMicros = micros(dbStart);
                assertThat(pending).noneMatch(Future::isDone);
                pauseMicros = micros(pauseStart);
            } finally {
                restart = System.nanoTime();
                docker.unpauseContainerCmd(id).exec();
            }
            long lag = verifyDelivery(pending, consumer, partition);
            long recoveryMicros = micros(restart);
            var after = JvmSample.read();
            try (var connection = pool.getConnection(); var sql = connection.createStatement();
                 var rows = sql.executeQuery("select count(*) from probe_writes where id between 1 and 100")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isEqualTo(RECORDS);
            }
            assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
            assertThat(pool.getHikariPoolMXBean().getThreadsAwaitingConnection()).isZero();
            System.out.printf(Locale.ROOT, "PROBE_COMBINED %d %d %d %d %d %d %d %d %d %d%n",
                    RECORDS, pauseMicros, dbMicros, waiters, recoveryMicros, lag,
                    before.heapKiB(), after.heapKiB(), after.count() - before.count(), after.ms() - before.ms());
        }
    }

    private static HikariDataSource openPool() {
        var config = new HikariConfig();
        config.setJdbcUrl(DB.getJdbcUrl());
        config.setUsername(DB.getUsername());
        config.setPassword(DB.getPassword());
        config.setMaximumPoolSize(2);
        config.setConnectionTimeout(10_000);
        config.addDataSourceProperty("socketTimeout", "10");
        return new HikariDataSource(config);
    }

    private static int insertRows(HikariDataSource pool, int writer) throws SQLException {
        try (var connection = pool.getConnection();
             var sql = connection.prepareStatement("insert into probe_writes select generate_series(?, ?, ?)")) {
            sql.setInt(1, writer + 1);
            sql.setInt(2, RECORDS);
            sql.setInt(3, WRITERS);
            return sql.executeUpdate();
        }
    }

    private long verifyDelivery(List<Future<RecordMetadata>> pending, KafkaConsumer<String, String> consumer,
                                TopicPartition partition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        for (int i = 0; i < RECORDS; i++) {
            var ack = pending.get(i).get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            assertThat(ack.offset()).isEqualTo(i + 1L);
        }
        int expected = 1;
        while (expected <= RECORDS && System.nanoTime() < deadline) {
            for (var record : consumer.poll(Duration.ofMillis(200))) {
                assertThat(record.offset()).isEqualTo((long) expected);
                assertThat(mapper.readValue(record.value(), TenantSettlementEvent.class))
                        .isEqualTo(new TenantSettlementEvent(1, expected++));
            }
        }
        assertThat(expected).isEqualTo(RECORDS + 1);
        var timeout = Duration.ofSeconds(5);
        long end = consumer.endOffsets(List.of(partition), timeout).get(partition);
        assertThat(end).isEqualTo(RECORDS + 1L);
        long lag = end - consumer.position(partition, timeout);
        assertThat(lag).isZero();
        return lag;
    }

    private static long micros(long start) {
        return TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - start);
    }

    private record JvmSample(long heapKiB, long count, long ms) {
        static JvmSample read() {
            var collectors = ManagementFactory.getGarbageCollectorMXBeans();
            return new JvmSample(ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / 1024,
                    collectors.stream().mapToLong(GarbageCollectorMXBean::getCollectionCount).filter(v -> v >= 0).sum(),
                    collectors.stream().mapToLong(GarbageCollectorMXBean::getCollectionTime).filter(v -> v >= 0).sum());
        }
    }
}
