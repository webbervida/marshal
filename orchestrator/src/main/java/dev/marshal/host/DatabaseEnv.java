package dev.marshal.host;

import dev.marshal.store.ConnectionFactory;
import java.util.Map;

/**
 * The event-store connection settings of a deployment: {@code MARSHAL_DB} (JDBC URL, required),
 * {@code MARSHAL_DB_USER} and {@code MARSHAL_DB_PASSWORD}. Nothing is defaulted silently: a
 * missing URL is an error, so a command never writes to a database the operator did not name.
 */
public final class DatabaseEnv {
    private DatabaseEnv() {}

    public static ConnectionFactory fromEnvironment() {
        return from(System.getenv());
    }

    static ConnectionFactory from(Map<String, String> env) {
        String url = env.get("MARSHAL_DB");
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("MARSHAL_DB is not set (expected a JDBC URL such as "
                    + "jdbc:postgresql://localhost:5432/marshal)");
        }
        return ConnectionFactory.driverManager(url, env.get("MARSHAL_DB_USER"), env.get("MARSHAL_DB_PASSWORD"));
    }
}
