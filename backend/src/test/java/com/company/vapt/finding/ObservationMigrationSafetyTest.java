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
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObservationMigrationSafetyTest {
    private static final Set<String> CURRENT_MIGRATIONS = Set.of(
            "V1__baseline.sql",
            "V2__cmdb_normalized_lookup.sql",
            "V3__performance_composite_indexes_h2.sql",
            "V4__historical_snapshot_archive_h2.sql");

    @Test
    void currentSchemaBaselineAndOptimizationMigrationsAreSeparatedByDialect() throws Exception {
        Path rootDir = Path.of(getClass().getResource("/db/migration").toURI());
        Path h2Dir = Path.of(getClass().getResource("/db/migration/h2").toURI());
        Path postgresDir = Path.of(getClass().getResource("/db/migration/postgresql").toURI());

        try (var rootFiles = Files.list(rootDir)) {
            assertTrue(rootFiles.noneMatch(path -> path.getFileName().toString().matches("V\\d+__.*\\.sql")),
                    "Dialect-specific SQL must not be duplicated in the shared migration root");
        }
        assertEquals(CURRENT_MIGRATIONS, migrationNames(h2Dir));
        assertEquals(Set.of("V1__baseline.sql", "V2__cmdb_normalized_lookup.sql",
                        "V3__performance_composite_indexes_postgresql.sql",
                        "V4__historical_snapshot_archive_postgresql.sql"), migrationNames(postgresDir));

        String h2Baseline = resource("/db/migration/h2/V1__baseline.sql").strip();
        String postgresBaseline = resource("/db/migration/postgresql/V1__baseline.sql").strip();
        assertEquals(h2Baseline, postgresBaseline, "Current baseline schema must remain aligned");
        for (String report : new String[]{"internal_va", "gcp_va", "wiz_va", "verizon_network_pt", "verizon_gcp_pt", "appsec_findings_pt"}) {
            assertTrue(h2Baseline.contains("CREATE TABLE " + report + "_finding"), "Missing finding table for " + report);
            assertTrue(h2Baseline.contains("CREATE TABLE " + report + "_reconciliation"), "Missing reconciliation table for " + report);
            assertTrue(h2Baseline.contains("CREATE TABLE " + report + "_batch_presence"), "Missing batch presence table for " + report);
            assertTrue(h2Baseline.contains("CREATE TABLE " + report + "_finding_change"), "Missing finding change table for " + report);
            assertTrue(h2Baseline.contains("CREATE TABLE import_" + report + "_batch"), "Missing import batch table for " + report);
        }

        assertEquals(resource("/db/migration/h2/V2__cmdb_normalized_lookup.sql").replace("RANDOM_UUID()", "gen_random_uuid()").strip(),
                resource("/db/migration/postgresql/V2__cmdb_normalized_lookup.sql").strip(),
                "The only UUID default difference should use the native function for each database");
        for (String suffix : new String[]{"performance_composite_indexes", "historical_snapshot_archive"}) {
            String h2 = resource("/db/migration/h2/V" + (suffix.startsWith("performance") ? "3" : "4")
                    + "__" + suffix + "_h2.sql").replace("(H2).", "(PostgreSQL).").strip();
            String postgres = resource("/db/migration/postgresql/V" + (suffix.startsWith("performance") ? "3" : "4")
                    + "__" + suffix + "_postgresql.sql").strip();
            assertEquals(h2, postgres, "H2/PostgreSQL optimization DDL drift for " + suffix);
        }
    }

    @Test
    void flywayUsesVendorLocationsAndProtectsTheCurrentSchema() throws IOException {
        String config = resource("/application.yml");
        assertTrue(config.contains("locations: classpath:db/migration/{vendor}"));
        assertTrue(config.contains("clean-disabled: true"));
        assertTrue(config.contains("ddl-auto: validate"));

        String h2Config = resource("/application-dev.yml");
        assertTrue(h2Config.contains("locations: classpath:db/migration/h2"));

        String postgresConfig = resource("/application-postgresql.yml");
        assertTrue(postgresConfig.contains("locations: classpath:db/migration/postgresql"));
        assertTrue(postgresConfig.contains("clean-disabled: true"));
        assertTrue(postgresConfig.contains("ddl-auto: validate"));
    }

    private Set<String> migrationNames(Path directory) throws IOException {
        try (var paths = Files.list(directory)) {
            return paths.map(path -> path.getFileName().toString())
                    .filter(name -> name.matches("V\\d+__.*\\.sql"))
                    .collect(Collectors.toSet());
        }
    }

    private String resource(String path) throws IOException {
        try (InputStream stream = getClass().getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("Missing resource " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
