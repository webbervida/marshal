package dev.marshal.testing;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.marshal.store.ConnectionFactory;
import dev.marshal.store.Schema;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * The integration-test database for packages outside {@code dev.marshal.store}: env {@code
 * MARSHAL_TEST_DB} (JDBC URL), {@code MARSHAL_TEST_DB_USER}, {@code MARSHAL_TEST_DB_PASSWORD}. The
 * user must own the tables (tamper tests disable triggers). Unreachable means skipped, not failed.
 */
public final class TestPostgres {
    private static final String URL = env("MARSHAL_TEST_DB", "jdbc:postgresql://localhost:55433/marshal");
    private static final ConnectionFactory FACTORY = ConnectionFactory.driverManager(
            URL, env("MARSHAL_TEST_DB_USER", "marshal"), env("MARSHAL_TEST_DB_PASSWORD", "marshal"));

    private TestPostgres() {}

    /** A factory for a migrated database; skips the calling test if Postgres is unreachable. */
    public static ConnectionFactory migrated() {
        try (Connection c = FACTORY.open()) {
            Schema.migrate(c);
        } catch (SQLException e) {
            assumeTrue(false, "Postgres unreachable at " + URL + " (set MARSHAL_TEST_DB): " + e.getMessage());
        }
        return FACTORY;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
