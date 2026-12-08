package dev.marshal.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.marshal.store.ConnectionFactory;
import dev.marshal.testing.TestPostgres;
import java.sql.Connection;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * One orchestrator process per run. Found by an adversarial review (2026-12-07): two `marshal run` processes on
 * the same run both executed every node.
 */
class RunLeaseTest {

    @Test
    void aSecondProcessOnTheSameRunIsRefusedUntilTheFirstEnds() throws Exception {
        ConnectionFactory db = TestPostgres.migrated();
        String run = "lease-" + UUID.randomUUID();
        Connection first = RunCommand.holdRunLease(db, run);
        assertThatThrownBy(() -> RunCommand.holdRunLease(db, run)).hasMessageContaining("another marshal process");
        try (Connection other = RunCommand.holdRunLease(db, run + "-other")) {
            assertThat(other.isClosed()).isFalse(); // other runs are unaffected
        }
        first.close(); // the process ends: the database releases the lease
        try (Connection again = RunCommand.holdRunLease(db, run)) {
            assertThat(again.isClosed()).isFalse();
        }
    }
}
