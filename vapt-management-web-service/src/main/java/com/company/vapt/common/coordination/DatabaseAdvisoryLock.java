package com.company.vapt.common.coordination;

import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/** Session-scoped PostgreSQL lock used to coordinate long-running work across app instances. */
@Component
public class DatabaseAdvisoryLock {
    private final DataSource dataSource;
    private final ConcurrentHashMap<String, ReentrantLock> localLocks = new ConcurrentHashMap<>();

    public DatabaseAdvisoryLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /** Returns null when another instance holds the key. */
    public Lease tryAcquire(String key) {
        try {
            Connection connection = dataSource.getConnection();
            if (connection.getMetaData().getDatabaseProductName().toLowerCase(java.util.Locale.ROOT).contains("postgres")) {
                try (PreparedStatement statement = connection.prepareStatement("select pg_try_advisory_lock(hashtextextended(?, 0))")) {
                    statement.setString(1, key);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next() || !result.getBoolean(1)) {
                            connection.close();
                            return null;
                        }
                    }
                } catch (SQLException failure) {
                    connection.close();
                    throw failure;
                }
                return new Lease(connection, null, key);
            }
            connection.close();
            ReentrantLock lock = localLocks.computeIfAbsent(key, ignored -> new ReentrantLock());
            return lock.tryLock() ? new Lease(null, lock, key) : null;
        } catch (SQLException failure) {
            throw new IllegalStateException("Could not acquire shared worker lock", failure);
        }
    }

    public static final class Lease implements AutoCloseable {
        private final Connection connection;
        private final ReentrantLock localLock;
        private final String key;

        private Lease(Connection connection, ReentrantLock localLock, String key) {
            this.connection = connection;
            this.localLock = localLock;
            this.key = key;
        }

        @Override
        public void close() {
            if (localLock != null) {
                localLock.unlock();
                return;
            }
            try (PreparedStatement statement = connection.prepareStatement("select pg_advisory_unlock(hashtextextended(?, 0))")) {
                statement.setString(1, key);
                statement.execute();
            } catch (SQLException ignored) {
                // Closing the connection also releases a PostgreSQL session advisory lock.
            } finally {
                try { connection.close(); } catch (SQLException ignored) { }
            }
        }
    }
}
