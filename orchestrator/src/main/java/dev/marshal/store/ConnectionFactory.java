package dev.marshal.store;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/** Opens a new JDBC connection that the caller owns and closes. A seam for pooling later. */
@FunctionalInterface
public interface ConnectionFactory {

    Connection open() throws SQLException;

    static ConnectionFactory driverManager(String url, String user, String password) {
        return () -> DriverManager.getConnection(url, user, password);
    }
}
