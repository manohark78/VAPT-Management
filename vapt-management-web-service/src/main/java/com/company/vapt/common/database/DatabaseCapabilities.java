package com.company.vapt.common.database;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.Locale;

/** PostgreSQL detection and bounded enrichment sizing. */
@Component
public class DatabaseCapabilities {
    public enum DatabaseType { POSTGRESQL }

    private static final Logger log = LoggerFactory.getLogger(DatabaseCapabilities.class);

    private final DataSource dataSource;
    private final int enrichmentThreads;
    private final int chunkSize;
    private final int pageSize;

    public DatabaseCapabilities(
            DataSource dataSource,
            @Value("${vapt.performance.enrichment.postgres-threads:4}") int enrichmentThreads,
            @Value("${vapt.performance.enrichment.postgres-chunk-size:2000}") int chunkSize,
            @Value("${vapt.performance.enrichment.postgres-page-size:0}") int pageSize) {
        this.dataSource = dataSource;
        this.enrichmentThreads = Math.clamp(enrichmentThreads, 1, 16);
        this.chunkSize = Math.clamp(chunkSize, 100, 5000);
        this.pageSize = pageSize > 0 ? Math.clamp(pageSize, 5000, 10000)
                : Math.clamp(this.enrichmentThreads * this.chunkSize, 5000, 10000);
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
        log.info("Database detected: PostgreSQL (enrichmentThreads={}, chunkSize={}, pageSize={})",
                enrichmentThreads, chunkSize, getEnrichmentPageSize());
    }

    public DatabaseType getType() { return DatabaseType.POSTGRESQL; }
    public boolean isPostgreSQL() { return true; }
    public int getOptimalEnrichmentThreads() { return enrichmentThreads; }
    public int getOptimalChunkSize() { return chunkSize; }
    public int getEnrichmentPageSize() {
        return pageSize;
    }

}
