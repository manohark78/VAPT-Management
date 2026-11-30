package com.company.vapt.finding;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObservationMigrationSafetyTest {
    @Test
    void allMigrationVersionsStayPairedAcrossDatabaseLocations() throws IOException, URISyntaxException {
        Path h2Directory = Path.of(ObservationMigrationSafetyTest.class.getResource("/db/migration").toURI());
        Path postgresDirectory = Path.of(ObservationMigrationSafetyTest.class.getResource("/db/migration-postgresql").toURI());
        Set<String> h2Files;
        Set<String> postgresFiles;
        try (var files = Files.list(h2Directory)) {
            h2Files = files.map(path -> path.getFileName().toString()).filter(name -> name.matches("V\\d+__.*\\.sql"))
                    .collect(Collectors.toSet());
        }
        try (var files = Files.list(postgresDirectory)) {
            postgresFiles = files.map(path -> path.getFileName().toString()).filter(name -> name.matches("V\\d+__.*\\.sql"))
                    .collect(Collectors.toSet());
        }
        assertEquals(h2Files, postgresFiles, "every migration version must have both database variants");
        assertEquals(java.util.stream.IntStream.rangeClosed(1, 23).boxed().collect(Collectors.toSet()),
                migrationVersions(h2Directory), "H2 versions must be unique and contiguous from V1 through V23");
        assertEquals(migrationVersions(h2Directory), migrationVersions(postgresDirectory));
        for (String name : h2Files) {
            String h2 = normalizeSql(resource("/db/migration/" + name));
            String postgres = normalizeSql(resource("/db/migration-postgresql/" + name));
            if ("V16__align_comment_revision_text_type.sql".equals(name))
                h2 = h2.replace("ALTER COLUMN revision_text TEXT", "ALTER COLUMN revision_text TYPE TEXT");
            assertEquals(h2, postgres, "unexpected migration drift in " + name);
        }
    }

    @Test
    void v17IsSchemaOnlyAndDialectCopiesStayAligned() throws IOException {
        String h2 = resource("/db/migration/V17__six_physical_observation_tables.sql");
        String postgres = resource("/db/migration-postgresql/V17__six_physical_observation_tables.sql");

        assertFalse(h2.matches("(?is).*\\binsert\\s+into\\s+.*"), "V17 must never copy the full legacy table at startup");
        assertFalse(postgres.matches("(?is).*\\binsert\\s+into\\s+.*"), "PostgreSQL V17 must be schema-only too");
        assertEquals(h2.replace("CLOB", "TEXT").trim(), postgres.trim());
        for (String table : new String[] {"internal_va_observation", "gcp_va_observation", "wiz_va_observation",
                "appsec_findings_observation", "verizon_network_pt_observation", "verizon_gcp_pt_observation"}) {
            assertTrue(h2.contains("CREATE TABLE " + table));
        }
    }

    @Test
    void flywayDefaultTargetTracksCurrentH2SchemaAndProgressMigrationsMatch() throws IOException {
        String config = resource("/application.yml");
        assertTrue(config.contains("target: ${VAPT_FLYWAY_TARGET:23}"));
        assertTrue(config.contains("locations: classpath:db/migration"));
        assertTrue(config.contains("storage-mode: ${VAPT_OBSERVATION_STORAGE_MODE:legacy}"));
        String postgresConfig = resource("/application-postgresql.yml");
        assertTrue(postgresConfig.contains("locations: classpath:db/migration-postgresql"));
        assertTrue(postgresConfig.contains("target: ${VAPT_FLYWAY_TARGET}"),
                "PostgreSQL must require an explicit migration target while H2 defaults to V23");
        assertFalse(postgresConfig.contains("locations: classpath:db/migration,"), "PostgreSQL must not discover both locations");

        String h2 = resource("/db/migration/V19__observation_backfill_progress.sql");
        String postgres = resource("/db/migration-postgresql/V19__observation_backfill_progress.sql");
        assertEquals(h2.trim(), postgres.trim());
        assertTrue(h2.contains("CREATE TABLE observation_backfill_progress"));
        assertTrue(h2.contains("copy_cursor UUID"));
        assertTrue(h2.contains("verification_cursor UUID"));

        assertEquals(resource("/db/migration/V20__reconciliation_classification_semantics.sql").trim(),
                resource("/db/migration-postgresql/V20__reconciliation_classification_semantics.sql").trim());
        assertEquals(resource("/db/migration/V21__durable_reconciliation_chunk_checkpoints.sql").trim(),
                resource("/db/migration-postgresql/V21__durable_reconciliation_chunk_checkpoints.sql").trim());
        assertEquals(resource("/db/migration/V22__durable_cmdb_lookup_index_progress.sql").trim(),
                resource("/db/migration-postgresql/V22__durable_cmdb_lookup_index_progress.sql").trim());
        assertTrue(resource("/db/migration/V22__durable_cmdb_lookup_index_progress.sql")
                .contains("CREATE TABLE cmdb_lookup_index_progress"),
                "V22 must create the table mapped by CmdbLookupIndexProgress");
        assertTrue(resource("/db/migration/V22__durable_cmdb_lookup_index_progress.sql")
                .contains("started_at TIMESTAMP WITH TIME ZONE"), "Instant checkpoints require an explicit UTC-aware timestamp type");
        assertEquals(resource("/db/migration/V23__observation_enrichment_run_lineage.sql").trim(),
                resource("/db/migration-postgresql/V23__observation_enrichment_run_lineage.sql").trim());
    }

    @Test
    void migrationsPreserveLegacyObservationTableAndStartupDoesNotCutOver() throws IOException, URISyntaxException {
        for (String location : new String[] {"/db/migration", "/db/migration-postgresql"}) {
            Path directory = Path.of(ObservationMigrationSafetyTest.class.getResource(location).toURI());
            try (var files = Files.list(directory)) {
                for (Path migration : files.filter(path -> path.getFileName().toString().matches("V\\d+__.*\\.sql")).toList()) {
                    String sql = Files.readString(migration, StandardCharsets.UTF_8);
                    assertFalse(sql.matches("(?is).*\\bdrop\\s+table\\s+(if\\s+exists\\s+)?finding_observation\\b.*"),
                            "Migration must preserve legacy observation table: " + migration.getFileName());
                }
            }
        }
        assertTrue(resource("/application.yml").contains("storage-mode: ${VAPT_OBSERVATION_STORAGE_MODE:legacy}"));
    }

    private static Set<Integer> migrationVersions(Path directory) throws IOException {
        Map<Integer, String> byVersion = new java.util.TreeMap<>();
        try (var files = Files.list(directory)) {
            for (Path file : files.filter(path -> path.getFileName().toString().matches("V\\d+__.*\\.sql")).toList()) {
                String name = file.getFileName().toString();
                int version = Integer.parseInt(name.substring(1, name.indexOf("__")));
                assertTrue(byVersion.putIfAbsent(version, name) == null, "duplicate Flyway version " + version + " in " + directory);
            }
        }
        return byVersion.keySet();
    }

    private static String resource(String name) throws IOException {
        try (InputStream input = ObservationMigrationSafetyTest.class.getResourceAsStream(name)) {
            if (input == null) throw new IOException("Missing classpath resource: " + name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String normalizeSql(String sql) {
        return sql.replace("\uFEFF", "").replaceAll("(?m)^\\s*--.*$", "").replace("CLOB", "TEXT")
                .replaceAll("\\s+", " ").trim();
    }
}
