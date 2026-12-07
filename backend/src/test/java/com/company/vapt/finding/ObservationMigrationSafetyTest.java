package com.company.vapt.finding;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObservationMigrationSafetyTest {

    @Test
    void h2AndPostgresMigrationsAreSeparatedAndAligned() throws IOException, URISyntaxException {
        Path rootDir = Path.of(ObservationMigrationSafetyTest.class.getResource("/db/migration").toURI());
        Path h2Dir = Path.of(ObservationMigrationSafetyTest.class.getResource("/db/migration/h2").toURI());
        Path postgresDir = Path.of(ObservationMigrationSafetyTest.class.getResource("/db/migration/postgresql").toURI());

        try (var rootFiles = Files.list(rootDir)) {
            Set<String> sharedSql = rootFiles
                    .filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.matches("V\\d+__.*\\.sql"))
                    .collect(Collectors.toSet());
            assertTrue(sharedSql.isEmpty(), "Shared db/migration root must not contain V*.sql files when vendor directories are used");
        }

        Set<String> h2Files;
        Set<String> postgresFiles;
        try (var files = Files.list(h2Dir)) {
            h2Files = files.map(p -> p.getFileName().toString()).filter(n -> n.matches("V\\d+__.*\\.sql")).collect(Collectors.toSet());
        }
        try (var files = Files.list(postgresDir)) {
            postgresFiles = files.map(p -> p.getFileName().toString()).filter(n -> n.matches("V\\d+__.*\\.sql")).collect(Collectors.toSet());
        }

        assertEquals(Set.of("V1__baseline.sql"), h2Files);
        assertEquals(Set.of("V1__baseline.sql"), postgresFiles);

        String h2 = resource("/db/migration/h2/V1__baseline.sql");
        String postgres = resource("/db/migration/postgresql/V1__baseline.sql");
        assertEquals(h2.trim(), postgres.trim(), "H2 and PostgreSQL V1 baselines must stay schema-aligned");

        for (String report : new String[]{"internal_va", "gcp_va", "wiz_va", "verizon_network_pt", "verizon_gcp_pt", "appsec_findings_pt"}) {
            assertTrue(h2.contains("CREATE TABLE " + report + "_finding"), "Missing finding table for " + report);
            assertTrue(h2.contains("CREATE TABLE " + report + "_reconciliation"), "Missing reconciliation table for " + report);
            assertTrue(h2.contains("CREATE TABLE " + report + "_batch_presence"), "Missing batch_presence table for " + report);
            assertTrue(h2.contains("CREATE TABLE " + report + "_finding_change"), "Missing finding_change table for " + report);
            assertTrue(h2.contains("CREATE TABLE import_" + report + "_batch"), "Missing import batch table for " + report);
        }
    }

    @Test
    void flywayUsesVendorLocationsAndValidationConfig() throws IOException {
        String config = resource("/application.yml");
        assertTrue(config.contains("locations: classpath:db/migration/{vendor}"));
        assertTrue(config.contains("clean-disabled: true"));
        assertTrue(config.contains("ddl-auto: validate"));
        assertFalse(config.contains("classpath:db/migration,classpath:db/migration/{vendor}"), "Avoid duplicate migration locations");

        String postgresConfig = resource("/application-postgresql.yml");
        assertTrue(postgresConfig.contains("locations: classpath:db/migration/{vendor}"));
        assertTrue(postgresConfig.contains("clean-disabled: true"));
        assertTrue(postgresConfig.contains("ddl-auto: validate"));
    }

    private String resource(String path) throws IOException {
        try (InputStream stream = ObservationMigrationSafetyTest.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("Missing resource " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
