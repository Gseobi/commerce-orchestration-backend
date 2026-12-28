package io.github.gseobi.commerce.orchestration.integration;

import java.sql.SQLException;
import org.springframework.dao.DataAccessException;

final class FixtureReset {
    private FixtureReset() {}

    // Only the standalone, atomic TRUNCATE is safe to repeat. PostgreSQL rolls back
    // the deadlock victim before returning 40P01. Never repeat a test or Kafka work.
    static void run(Runnable truncate) {
        try {
            truncate.run();
        } catch (DataAccessException failure) {
            if (!(failure.getMostSpecificCause() instanceof SQLException sql)
                    || !"40P01".equals(sql.getSQLState())) {
                throw failure;
            }
            System.getLogger(FixtureReset.class.getName()).log(System.Logger.Level.WARNING,
                    "PostgreSQL fixture reset deadlock (40P01), retrying once");
            truncate.run();
        }
    }
}
