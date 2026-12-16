package com.company.vapt.config;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Paths;

/**
 * Configuration for Embedded PostgreSQL 18.7 in development environment.
 * 
 * The embedded database provides:
 * - Better performance for enrichment and reconciliation processes
 * - Production parity (same PostgreSQL engine as UAT/Prod)
 * - No code changes needed when deploying to UAT/Prod
 * 
 * The data directory is persistent. Tests use an isolated directory under target/.
 */
@Configuration
@Profile({"dev", "test"})
public class EmbeddedPostgresConfiguration {
    
    private static final Logger log = LoggerFactory.getLogger(EmbeddedPostgresConfiguration.class);
    
    /**
     * Creates and starts an embedded PostgreSQL 18.7 instance.
     * 
     * The database will:
     * - Run on port 5432 (can be connected via pgAdmin/DBVisualizer)
     * - Use default credentials: postgres/postgres
     * - Store data in ./data/embedded-postgres-data
     * - Automatically stop when Spring application shuts down
     * 
     * This bean is created with highest priority to ensure it starts before datasource.
     * 
     * @return EmbeddedPostgres instance
     * @throws IOException if PostgreSQL cannot be started
     */
    @Bean(initMethod = "", destroyMethod = "close")
    @Order(Integer.MIN_VALUE)
    public EmbeddedPostgres embeddedPostgres(
            @Value("${vapt.embedded-postgres.data-directory:./data/embedded-postgres-data}") String configuredDataDirectory,
            @Value("${vapt.embedded-postgres.port:5432}") int configuredPort,
            Environment environment) throws IOException {
        boolean testProfile = environment.acceptsProfiles(Profiles.of("test"));
        String dataDirectory = testProfile
                ? configuredDataDirectory + "-" + java.util.UUID.randomUUID()
                : configuredDataDirectory;
        int port = testProfile ? 0 : configuredPort;
        log.info("============================================================");
        log.info("Starting Embedded PostgreSQL 18.7...");
        log.info("============================================================");
        
        try {
            EmbeddedPostgres postgres = EmbeddedPostgres.builder()
                .setPort(port)
                .setDataDirectory(Paths.get(dataDirectory))
                .start();
            
            log.info("[OK] Embedded PostgreSQL 18.7 started successfully on port {}", postgres.getPort());
            log.info("[OK] Connection URL: jdbc:postgresql://localhost:{}/postgres", postgres.getPort());
            log.info("[OK] Username: postgres | Password: postgres");
            log.info("[OK] External tools (pgAdmin/DBVisualizer) can connect while app is running");
            log.info("============================================================");
            
            return postgres;
        } catch (IOException e) {
            log.error("[FAILED] Failed to start Embedded PostgreSQL", e);
            log.error("Common issues:");
            log.error("  - Port 5432 is already in use (another PostgreSQL running?)");
            log.error("  - Missing Microsoft Visual C++ 2013 Redistributable");
            log.error("  - Insufficient disk space or permissions");
            throw e;
        }
    }
    
    /**
     * Creates a DataSource that uses the embedded PostgreSQL connection.
     * This ensures the database is ready before Flyway or JPA try to connect.
     */
    @Bean
    @Primary
    @DependsOn("embeddedPostgres")
    public DataSource dataSource(EmbeddedPostgres embeddedPostgres) {
        log.info("Creating DataSource for Embedded PostgreSQL...");
        
        // Build a standard HikariCP datasource pointing to the embedded PostgreSQL
        DataSource dataSource = DataSourceBuilder.create()
            .url("jdbc:postgresql://localhost:" + embeddedPostgres.getPort() + "/postgres")
            .username("postgres")
            .password("postgres")
            .driverClassName("org.postgresql.Driver")
            .build();
        
        log.info("[OK] DataSource created and configured for Embedded PostgreSQL");
        
        return dataSource;
    }
}
