package com.company.vapt.common.database;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.Locale;

/**
 * Auto-detects the active database engine and provides adaptive concurrency,
 * chunking, and JDBC batching parameters for all report types.
 * 
 * Note: H2 support has been removed. This class now primarily supports PostgreSQL
 * but retains legacy configuration properties for backward compatibility.
 */
@Component
public class DatabaseCapabilities {

    public enum DatabaseType {
        @Deprecated // H2 has been removed from the project
        H2,
        POSTGRESQL
    }

    private static final Logger log = LoggerFactory.getLogger(DatabaseCapabilities.class);

    private final DataSource dataSource;
    private final int h2Threads;  // Legacy property, kept for backward compatibility
    private final int postgresThreads;
    private final int h2ChunkSize;  // Legacy property, kept for backward compatibility
    private final int postgresChunkSize;
    private final int h2BatchSize;  // Legacy property, kept for backward compatibility
    private final int postgresBatchSize;

    private volatile DatabaseType type = DatabaseType.POSTGRESQL;  // Default to PostgreSQL

    public DatabaseCapabilities(
            DataSource dataSource,
            @Value("${vapt.performance.enrichment.h2-threads:2}") int h2Threads,
            @Value("${vapt.performance.enrichment.postgres-threads:4}") int postgresThreads,
            @Value("${vapt.performance.enrichment.h2-chunk-size:1000}") int h2ChunkSize,
            @Value("${vapt.performance.enrichment.postgres-chunk-size:2000}") int postgresChunkSize,
            @Value("${vapt.performance.jdbc.h2-batch-size:500}") int h2BatchSize,
            @Value("${vapt.performance.jdbc.postgres-batch-size:1000}") int postgresBatchSize) {
        this.dataSource = dataSource;
        this.h2Threads = Math.max(1, h2Threads);
        this.postgresThreads = Math.max(1, postgresThreads);
        this.h2ChunkSize = Math.max(100, h2ChunkSize);
        this.postgresChunkSize = Math.max(100, postgresChunkSize);
        this.h2BatchSize = Math.max(50, h2BatchSize);
        this.postgresBatchSize = Math.max(50, postgresBatchSize);
    }

    @PostConstruct
    public void detect() {
        try (Connection conn = dataSource.getConnection()) {
            String product = conn.getMetaData().getDatabaseProductName();
            if (product != null && product.toLowerCase(Locale.ROOT).contains("postgres")) {
                this.type = DatabaseType.POSTGRESQL;
            } else {
                this.type = DatabaseType.H2;
            }
        } catch (Exception e) {
            log.warn("Unable to inspect DataSource metadata; defaulting to PostgreSQL capabilities: {}", e.getMessage());
            this.type = DatabaseType.POSTGRESQL;
        }
        log.info("Database detected: {} - Applying optimizations (enrichmentThreads={}, chunkSize={}, jdbcBatchSize={})",
                type,
                getOptimalEnrichmentThreads(),
                getOptimalChunkSize(),
                getOptimalJdbcBatchSize());
    }

    public DatabaseType getType() {
        return type;
    }

    public boolean isH2() {
        return type == DatabaseType.H2;
    }

    public boolean isPostgreSQL() {
        return type == DatabaseType.POSTGRESQL;
    }

    public int getOptimalEnrichmentThreads() {
        return isPostgreSQL() ? postgresThreads : h2Threads;
    }

    public int getOptimalChunkSize() {
        return isPostgreSQL() ? postgresChunkSize : h2ChunkSize;
    }

    public int getOptimalJdbcBatchSize() {
        return isPostgreSQL() ? postgresBatchSize : h2BatchSize;
    }
}
