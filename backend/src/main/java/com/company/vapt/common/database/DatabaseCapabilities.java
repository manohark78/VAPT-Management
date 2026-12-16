package com.company.vapt.common.database;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.Locale;

/** PostgreSQL capabilities used to size import, enrichment, and JDBC batches. */
@Component
public class DatabaseCapabilities {
    public enum DatabaseType { POSTGRESQL }

    private static final Logger log = LoggerFactory.getLogger(DatabaseCapabilities.class);

    private final DataSource dataSource;
    private final int enrichmentThreads;
    private final int chunkSize;
    private final int jdbcBatchSize;

    public DatabaseCapabilities(
            DataSource dataSource,
            @Value("${vapt.performance.enrichment.postgres-threads:4}") int enrichmentThreads,
            @Value("${vapt.performance.enrichment.postgres-chunk-size:2000}") int chunkSize,
            @Value("${vapt.performance.jdbc.postgres-batch-size:1000}") int jdbcBatchSize) {
        this.dataSource = dataSource;
        this.enrichmentThreads = Math.max(1, enrichmentThreads);
        this.chunkSize = Math.max(100, chunkSize);
        this.jdbcBatchSize = Math.max(50, jdbcBatchSize);
    }

    @PostConstruct
    public void detect() {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            if (product == null || !product.toLowerCase(Locale.ROOT).contains("postgres")) {
                throw new IllegalStateException("PostgreSQL is required; connected database is " + product);
            }
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to verify the required PostgreSQL database", exception);
        }
        log.info("Database detected: PostgreSQL - Applying optimizations (enrichmentThreads={}, chunkSize={}, jdbcBatchSize={})",
                enrichmentThreads, chunkSize, jdbcBatchSize);
    }

    public DatabaseType getType() { return DatabaseType.POSTGRESQL; }
    public boolean isPostgreSQL() { return true; }
    public int getOptimalEnrichmentThreads() { return enrichmentThreads; }
    public int getOptimalChunkSize() { return chunkSize; }
    public int getOptimalJdbcBatchSize() { return jdbcBatchSize; }
}
