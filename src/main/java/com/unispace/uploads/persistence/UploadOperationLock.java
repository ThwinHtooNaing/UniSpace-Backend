package com.unispace.uploads.persistence;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@ConditionalOnProperty(name = "unispace.uploads.enabled", havingValue = "true")
public class UploadOperationLock {
    private final DataSource dataSource;
    private final Semaphore remoteOperations = new Semaphore(3);

    public UploadOperationLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /** Keep a connection-scoped lock across remote I/O. Business transactions use separate connections. */
    public <T> Optional<T> tryRun(String key, Supplier<T> action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Remote upload operation inside a transaction");
        }
        if (!remoteOperations.tryAcquire()) return Optional.empty();
        String lock = "unispace:" + key;
        try (var connection = dataSource.getConnection()) {
            if (!query(connection, "SELECT GET_LOCK(?,0)", lock)) return Optional.empty();
            try {
                return Optional.of(action.get());
            } finally {
                try {
                    if (!query(connection, "SELECT RELEASE_LOCK(?)", lock)) {
                        throw new SQLException("Upload operation lock lost");
                    }
                } catch (SQLException lost) {
                    connection.abort(Runnable::run);
                    throw lost;
                }
            }
        } catch (SQLException unavailable) {
            throw new UncategorizedSQLException("Upload operation coordination", null, unavailable);
        } finally {
            remoteOperations.release();
        }
    }

    private static boolean query(Connection connection, String sql, String lock) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, lock);
            statement.setQueryTimeout(5);
            try (var rows = statement.executeQuery()) {
                return rows.next() && rows.getInt(1) == 1;
            }
        }
    }
}
