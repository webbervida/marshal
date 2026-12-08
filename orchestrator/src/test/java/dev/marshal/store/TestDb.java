package dev.marshal.store;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * The integration-test database: env {@code MARSHAL_TEST_DB} (JDBC URL), {@code
 * MARSHAL_TEST_DB_USER}, {@code MARSHAL_TEST_DB_PASSWORD}. The user must own the tables, because
 * tamper tests disable triggers. Tests are skipped, not failed, when the database is unreachable.
 */
final class TestDb {
    private static final String URL = env("MARSHAL_TEST_DB", "jdbc:postgresql://localhost:55433/marshal");
    private static final ConnectionFactory FACTORY = ConnectionFactory.driverManager(
            URL, env("MARSHAL_TEST_DB_USER", "marshal"), env("MARSHAL_TEST_DB_PASSWORD", "marshal"));

    private TestDb() {}

    /** A factory for a migrated database; skips the calling test if Postgres is unreachable. */
    static ConnectionFactory migrated() {
        try (Connection c = FACTORY.open()) {
            Schema.migrate(c);
        } catch (SQLException e) {
            assumeTrue(false, "Postgres unreachable at " + URL + " (set MARSHAL_TEST_DB): " + e.getMessage());
        }
        return FACTORY;
    }

    /** Runs {@code sql} as the table owner with the append-only triggers disabled. */
    static void asOwnerBypassingTriggers(String sql) throws SQLException {
        try (Connection c = FACTORY.open();
                Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("ALTER TABLE events DISABLE TRIGGER USER");
            s.execute("ALTER TABLE blobs DISABLE TRIGGER USER");
            s.execute(sql);
            s.execute("ALTER TABLE events ENABLE TRIGGER USER");
            s.execute("ALTER TABLE blobs ENABLE TRIGGER USER");
            c.commit();
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
