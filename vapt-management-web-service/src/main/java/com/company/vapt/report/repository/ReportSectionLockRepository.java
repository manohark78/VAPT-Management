package com.company.vapt.report.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;

/** Uses transaction-scoped PostgreSQL advisory locks for canonical report sections. */
@Repository
public class ReportSectionLockRepository {
    private final JdbcTemplate jdbc;

    public ReportSectionLockRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void lock(String sectionId) {
        lock(sectionId, false);
    }

    public void lockShared(String sectionId) {
        lock(sectionId, true);
    }

    private void lock(String sectionId, boolean shared) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    shared ? "select pg_advisory_xact_lock_shared(hashtextextended(?, 0))"
                            : "select pg_advisory_xact_lock(hashtextextended(?, 0))")) {
                statement.setString(1, "report-import:" + sectionId);
                try (var result = statement.executeQuery()) {
                    while (result.next()) { /* Consume the advisory-lock result before releasing the connection. */ }
                }
            }
            return null;
        });
    }
}
