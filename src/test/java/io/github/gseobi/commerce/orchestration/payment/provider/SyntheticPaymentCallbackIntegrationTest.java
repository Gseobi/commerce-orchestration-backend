package io.github.gseobi.commerce.orchestration.payment.provider;

import static io.github.gseobi.commerce.orchestration.payment.provider.SyntheticPaymentCallbackVerifier.Result.*;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier.Candidate;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest
class SyntheticPaymentCallbackIntegrationTest extends TestcontainersIntegrationSupport {
    private static final long NOW = 1_800_000_000L;
    private static final byte[] KEY = new byte[32];
    private static final UUID EVENT = new UUID(3, 5);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SyntheticPaymentCallbackVerifier.Receipts receipts;

    @BeforeEach
    void setupMerchants() {
        jdbc.update("""
                insert into merchants(id,code,name,status,timezone,default_recovery_policy,created_at,updated_at)
                values (1,'CB1','Shop','ACTIVE','UTC','MANUAL_REVIEW',now(),now()),
                       (2,'CB2','Shop','ACTIVE','UTC','MANUAL_REVIEW',now(),now())
                """);
    }

    @Test
    void simultaneousVerifiersAndRestartUseSameTenantReceipt() throws Exception {
        var gate = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> submit(1, 400, gate));
            var second = executor.submit(() -> submit(1, 400, gate));
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(FIRST_SEEN, DUPLICATE);
        }
        assertThat(submit(1, 400, null)).isEqualTo(DUPLICATE);
        assertThat(submit(1, 401, null)).isEqualTo(REJECTED);
        assertThat(submit(2, 400, null)).isEqualTo(FIRST_SEEN);
        assertThat(jdbc.queryForObject("select count(*) from synthetic_callback_receipts", Long.class)).isEqualTo(2);
    }

    @Test
    void windowLimitDoesNotForgetOldEventIds() throws Exception {
        jdbc.update("""
                insert into synthetic_callback_receipts(merchant_id,event_id,payload_hash,issued_at)
                select 1,gen_random_uuid(),decode(repeat('01',32),'hex'),? from generate_series(1,1024)
                """, NOW - 300);
        assertThat(submit(1, 400, null)).isEqualTo(BUSY);
        jdbc.update("update synthetic_callback_receipts set issued_at = ?", NOW - 301);
        assertThat(submit(1, 400, null)).isEqualTo(FIRST_SEEN);
        assertThat(jdbc.queryForObject("select count(*) from synthetic_callback_receipts", Long.class))
                .isEqualTo(1025);
    }

    private SyntheticPaymentCallbackVerifier.Result submit(long merchant, long amount, CyclicBarrier gate)
            throws Exception {
        var clock = Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC);
        var verifier = new SyntheticPaymentCallbackVerifier(merchant, clock, KEY, receipts);
        var candidate = new Candidate(merchant, 2, 3, BigDecimal.valueOf(amount), "KRW");
        String body = "synthetic-recheck-v1|" + merchant + "|2|3|" + amount + "|KRW|" + EVENT + "|" + NOW;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
        byte[] signature = mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        if (gate != null) {
            gate.await(10, TimeUnit.SECONDS);
        }
        return verifier.verify(candidate, EVENT, NOW, signature);
    }
}
