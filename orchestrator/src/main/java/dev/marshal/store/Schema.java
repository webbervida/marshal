package dev.marshal.store;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Objects;

/**
 * Applies {@code marshal/schema.sql}. The script is idempotent and runs in one transaction under
 * an advisory lock, so concurrent or repeated migrations are safe.
 */
public final class Schema {
    private static final String RESOURCE = "/marshal/schema.sql";

    private Schema() {}

    public static void migrate(Connection c) {
        String script = load();
        Sql.inTransaction(c, Connection.TRANSACTION_READ_COMMITTED, tx -> {
            try (Statement s = tx.createStatement()) {
                s.execute(script);
            }
            return null;
        });
    }

    private static String load() {
        try (InputStream in = Objects.requireNonNull(
                Schema.class.getResourceAsStream(RESOURCE), "missing classpath resource " + RESOURCE)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
