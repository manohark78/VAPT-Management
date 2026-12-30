package com.company.vapt.config;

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

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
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
     * - Use the local postgres role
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
    public Object embeddedPostgres(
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
            Class<?> embeddedPostgresClass = Class.forName("io.zonky.test.db.postgres.embedded.EmbeddedPostgres");
            Object builder = embeddedPostgresClass.getMethod("builder").invoke(null);
            builder = builder.getClass().getMethod("setPort", int.class).invoke(builder, port);
            // Zonky otherwise initializes and deletes even an explicitly supplied data directory.
            builder = builder.getClass().getMethod("setCleanDataDirectory", boolean.class)
                    .invoke(builder, testProfile);
            builder = builder.getClass().getMethod("setServerConfig", String.class, String.class)
                    .invoke(builder, "listen_addresses", "localhost");
            // Opt-in durability for restart validation. Keep working development profiles unchanged.
            if (environment.getProperty("vapt.embedded-postgres.durable",Boolean.class,false)) {
                for (String setting : java.util.List.of("fsync","synchronous_commit","full_page_writes")) {
                    builder = builder.getClass().getMethod("setServerConfig",String.class,String.class)
                            .invoke(builder,setting,"on");
                }
            }
            String walLimit = environment.getProperty("vapt.embedded-postgres.max-wal-size");
            if (walLimit != null && !walLimit.isBlank()) {
                builder = builder.getClass().getMethod("setServerConfig", String.class, String.class)
                        .invoke(builder, "max_wal_size", walLimit);
            }
            try {
                builder = builder.getClass().getMethod("setDataDirectory", java.nio.file.Path.class)
                        .invoke(builder, Paths.get(dataDirectory));
            } catch (NoSuchMethodException ignored) {
                builder = builder.getClass().getMethod("setDataDirectory", java.io.File.class)
                        .invoke(builder, Paths.get(dataDirectory).toFile());
            }
            Object postgres = builder.getClass().getMethod("start").invoke(builder);
            int actualPort = ((Number) postgres.getClass().getMethod("getPort").invoke(postgres)).intValue();
            
            log.info("[OK] Embedded PostgreSQL 18.7 started successfully on port {}", actualPort);
            log.info("[OK] Connection URL: jdbc:postgresql://localhost:{}/postgres", actualPort);
            log.info("[OK] Local database user: postgres");
            log.info("[OK] External tools (pgAdmin/DBVisualizer) can connect while app is running");
            log.info("============================================================");
            
            return postgres;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            log.error("[FAILED] Failed to start Embedded PostgreSQL", cause);
            if (cause instanceof IOException io) throw io;
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw new IOException("Embedded PostgreSQL startup failed", cause);
        } catch (ClassNotFoundException e) {
            throw new IOException("Embedded PostgreSQL needs the Maven dev profile. Run start-vapt.ps1 "
                    + "or mvn -Pdev spring-boot:run. For an external database select postgresql or prod.", e);
        } catch (ReflectiveOperationException e) {
            log.error("[FAILED] Embedded PostgreSQL reflection error", e);
            throw new IOException("Embedded PostgreSQL development dependency is missing or incompatible: " + e.getMessage(), e);
        }
    }
    
    /**
     * Creates a DataSource that uses the embedded PostgreSQL connection.
     * This ensures the database is ready before Flyway or JPA try to connect.
     */
    @Bean
    @Primary
    @DependsOn("embeddedPostgres")
    @org.springframework.boot.context.properties.ConfigurationProperties("spring.datasource.hikari")
    public com.zaxxer.hikari.HikariDataSource dataSource(@org.springframework.beans.factory.annotation.Qualifier("embeddedPostgres") Object embeddedPostgres) {
        log.info("Creating DataSource for Embedded PostgreSQL...");
        
        // Build a standard HikariCP datasource pointing to the embedded PostgreSQL
        try {
        int port = ((Number) embeddedPostgres.getClass().getMethod("getPort").invoke(embeddedPostgres)).intValue();
        var dataSource = DataSourceBuilder.create().type(com.zaxxer.hikari.HikariDataSource.class)
            .url("jdbc:postgresql://localhost:" + port + "/postgres")
            .username("postgres")
            .password("postgres")
            .driverClassName("org.postgresql.Driver")
            .build();
        
        log.info("[OK] DataSource created and configured for Embedded PostgreSQL");
        
        return dataSource;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not read the embedded PostgreSQL port", e);
        }
    }
}
