package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.IntegerDeserializer;
import org.apache.kafka.common.serialization.IntegerSerializer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
class BrokerRecoveryIntegrationTest {
    // Never pause the shared broker used by other suites.
    @Container
    private static final KafkaContainer BROKER =
            new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.0"));
    private static final TopicPartition PARTITION = new TopicPartition("probe-recovery", 0);
    private static final int BATCH = 100;

    @Test
    @Timeout(90)
    void queuedBatchSurvivesBrokerPauseWithoutGapsOrDuplicates() throws Exception {
        String bootstrap = BROKER.getBootstrapServers();
        try (var admin = AdminClient.create(Map.of("bootstrap.servers", bootstrap))) {
            admin.createTopics(List.of(new NewTopic(PARTITION.topic(), 1, (short) 1)))
                    .all().get(15, TimeUnit.SECONDS);
        }
        try (var producer = new KafkaProducer<Integer, Integer>(Map.of(
                "bootstrap.servers", bootstrap, "acks", "all", "enable.idempotence", true,
                "max.block.ms", 10000, "delivery.timeout.ms", 20000, "request.timeout.ms", 5000),
                new IntegerSerializer(), new IntegerSerializer());
             var consumer = new KafkaConsumer<Integer, Integer>(Map.of(
                     "bootstrap.servers", bootstrap, "enable.auto.commit", false),
                     new IntegerDeserializer(), new IntegerDeserializer())) {
            consumer.assign(List.of(PARTITION));
            consumer.seek(PARTITION, 0L);
            // Warm up metadata, the idempotent producer and the fetch connection.
            verifyBatch(send(producer, 0), consumer, 0);
            long baselineStart = System.nanoTime();
            verifyBatch(send(producer, BATCH), consumer, BATCH);
            long baseline = elapsedMicros(baselineStart);

            var docker = DockerClientFactory.instance().client();
            String id = BROKER.getContainerId();
            List<Future<RecordMetadata>> pending;
            long pauseDuration;
            long recoveryStart;
            docker.pauseContainerCmd(id).exec();
            try {
                long paused = System.nanoTime();
                pending = send(producer, 2 * BATCH);
                TimeUnit.MILLISECONDS.sleep(500);
                assertThat(pending).noneMatch(Future::isDone);
                pauseDuration = elapsedMicros(paused);
            } finally {
                recoveryStart = System.nanoTime();
                docker.unpauseContainerCmd(id).exec();
            }
            verifyBatch(pending, consumer, 2 * BATCH);
            long recovery = elapsedMicros(recoveryStart);
            long resumedStart = System.nanoTime();
            verifyBatch(send(producer, 3 * BATCH), consumer, 3 * BATCH);
            long resumed = elapsedMicros(resumedStart);
            assertThat(consumer.endOffsets(List.of(PARTITION), Duration.ofSeconds(5)).get(PARTITION))
                    .isEqualTo(4L * BATCH);
            System.out.printf(java.util.Locale.ROOT, "PROBE_KAFKA %d %d %d %d %d%n",
                    BATCH, baseline, pauseDuration, recovery, resumed);
        }
    }

    private static List<Future<RecordMetadata>> send(KafkaProducer<Integer, Integer> producer, int start) {
        List<Future<RecordMetadata>> pending = new ArrayList<>(BATCH);
        for (int i = 0; i < BATCH; i++) {
            pending.add(producer.send(new ProducerRecord<>(PARTITION.topic(), 0, 1, start + i)));
        }
        return pending;
    }

    private static void verifyBatch(List<Future<RecordMetadata>> pending, KafkaConsumer<Integer, Integer> consumer,
            int start) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        for (int i = 0; i < BATCH; i++) {
            var metadata = pending.get(i).get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            assertThat(metadata.offset()).isEqualTo((long) start + i);
        }
        int expected = start;
        while (expected < start + BATCH && System.nanoTime() < deadline) {
            for (var record : consumer.poll(Duration.ofMillis(200))) {
                assertThat(record.offset()).isEqualTo((long) expected);
                assertThat(record.value()).isEqualTo(expected++);
            }
        }
        assertThat(expected).isEqualTo(start + BATCH);
    }

    private static long elapsedMicros(long start) {
        return TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - start);
    }
}
