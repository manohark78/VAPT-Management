package com.company.vapt.finding;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObservationMigrationSafetyTest {
    private static final Set<String> POSTGRES_MIGRATIONS = Set.of(
            "V1__baseline.sql",
            "V2__cmdb_normalized_lookup.sql",
            "V3__performance_composite_indexes_postgresql.sql",
            "V4__historical_snapshot_archive_postgresql.sql",
            "V5__performance_indexes_postgresql.sql",
            "V6__report_and_cmdb_effective_dates.sql",
            "V7__report_timeline_and_comment_indexes.sql",
            "V8__cmdb_dataset_upload_locks.sql",
            "V9__bulk_remediation_group_indexes.sql",
            "V10__owner_email_scope_indexes.sql",
            "V11__persistent_export_jobs.sql",
            "V12__comment_versions_and_export_heartbeats.sql",
            "V13__shared_sessions.sql",
            "V14__report_publication.sql",
            "V15__lean_private_publication_indexes.sql",
            "V16__separate_publication_lineage_links.sql",
            "V18__rca_reopen_tasks.sql",
            "V19__weekly_report_hash_lock.sql",
            "V20__scoped_totals.sql",
            "V21__publication_outbox.sql",
            "V22__backfill_report_totals.sql",
            "V23__dashboard_read_models.sql",
            "V24__scoped_dashboard_reads.sql",
            "V25__source_retention.sql",
            "V26__reduce_publication_index_writes.sql",
            "V27__cmdb_mapping_refresh.sql",
            "V28__archive_page_lookup.sql",
            "V29__report_browse_models.sql");

    @Test
    void onlyPostgresqlMigrationsRemainAndAllVersionsArePresent() throws Exception {
        Path root = Path.of(getClass().getResource("/db/migration").toURI());
        Path postgres = root.resolve("postgresql");
        assertFalse(Files.exists(root.resolve("h2")), "H2 migrations must be removed");
        try (var rootFiles = Files.list(root)) {
            assertTrue(rootFiles.noneMatch(path -> path.getFileName().toString().matches("V\\d+__.*\\.sql")));
        }
        assertEquals(POSTGRES_MIGRATIONS, migrationNames(postgres));

        String config = resource("/application.yml");
        assertTrue(config.contains("locations: classpath:db/migration/postgresql"));
        assertTrue(config.contains("clean-disabled: true"));
        assertTrue(config.contains("ddl-auto: validate"));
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
