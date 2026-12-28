package io.github.gseobi.commerce.orchestration.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;

class FixtureResetTest {
    @Test
    void retriesOnlyOnceAfterADeadlock() {
        var calls = new AtomicInteger();
        FixtureReset.run(() -> {
            if (calls.incrementAndGet() == 1) {
                throw failure("40P01");
            }
        });
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void propagatesPersistentDeadlockAndOtherLockFailures() {
        for (String state : new String[]{"40P01", "55P03"}) {
            var calls = new AtomicInteger();
            var error = failure(state);
            assertThatThrownBy(() -> FixtureReset.run(() -> {
                calls.incrementAndGet();
                throw error;
            })).isSameAs(error);
            assertThat(calls.get()).isEqualTo("40P01".equals(state) ? 2 : 1);
        }
    }

    private static PessimisticLockingFailureException failure(String state) {
        return new PessimisticLockingFailureException("fixture", new SQLException("fixture", state));
    }
}
