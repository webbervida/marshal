package dev.marshal.store;

import java.sql.Connection;
import java.sql.SQLException;

/** Transaction plumbing: commit on success, roll back on any failure, translate SQLException. */
final class Sql {
    private Sql() {}

    @FunctionalInterface
    interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    /** Runs {@code work} in one transaction on {@code c}, restoring auto-commit afterwards. */
    static <T> T inTransaction(Connection c, int isolation, Work<T> work) {
        try {
            c.setAutoCommit(false);
            c.setTransactionIsolation(isolation);
            try {
                T result = work.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new StoreException("database operation failed: " + e.getMessage(), e);
        }
    }
}
