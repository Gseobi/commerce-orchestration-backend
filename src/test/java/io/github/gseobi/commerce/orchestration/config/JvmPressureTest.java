package io.github.gseobi.commerce.orchestration.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class JvmPressureTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void sampleSettlementCodecInWarmedTestJvm() throws IOException {
        roundTrip(2_000);
        long[] batches = new long[100];
        long before = heapKiB();
        long high = before;
        var start = CollectionsSample.read();
        for (int i = 0; i < batches.length; i++) {
            long nanos = System.nanoTime();
            roundTrip(500);
            batches[i] = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - nanos);
            high = Math.max(high, heapKiB());
        }
        var end = CollectionsSample.read();
        Arrays.sort(batches);
        System.out.printf(Locale.ROOT, "PROBE_JVM %d %d %d %d %d %d %d%n",
                before, high, rssKiB(), end.count - start.count, end.millis - start.millis,
                batches[94], batches[98]);
    }

    private void roundTrip(int size) throws IOException {
        long sum = 0;
        for (long id = 1; id <= size; id++) {
            var bytes = mapper.writeValueAsBytes(new TenantSettlementEvent(1, id));
            sum += mapper.readValue(bytes, TenantSettlementEvent.class).orderId();
        }
        assertThat(sum).isEqualTo((long) size * (size + 1) / 2);
    }

    private static long heapKiB() {
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / 1024;
    }

    private static long rssKiB() throws IOException {
        var status = Path.of("/proc/self/status");
        if (!Files.isReadable(status)) {
            return 0;
        }
        try (var lines = Files.lines(status)) {
            return lines.filter(line -> line.startsWith("VmRSS:"))
                    .mapToLong(line -> Long.parseLong(line.split("\\s+")[1])).findFirst().orElse(0);
        }
    }

    private record CollectionsSample(long count, long millis) {
        static CollectionsSample read() {
            var collectors = ManagementFactory.getGarbageCollectorMXBeans();
            return new CollectionsSample(
                    collectors.stream().mapToLong(GarbageCollectorMXBean::getCollectionCount).filter(v -> v >= 0).sum(),
                    collectors.stream().mapToLong(GarbageCollectorMXBean::getCollectionTime).filter(v -> v >= 0).sum());
        }
    }
}
