package com.company.vapt.enrichment.persistence;

import com.company.vapt.common.database.DatabaseCapabilities;
import com.company.vapt.enrichment.entity.EnrichmentRun;
import com.company.vapt.enrichment.entity.ReportRecordEnrichment;
import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Universal bulk writer for per-report enrichment lineage rows.
 * Replaces hundreds of per-chunk save operations with adaptive JDBC batching.
 */
@Component
public class BulkEnrichmentWriter {

    private static final Logger log = LoggerFactory.getLogger(BulkEnrichmentWriter.class);

    private final JdbcTemplate jdbc;
    private final EnrichmentRunRepository runs;
    private final DatabaseCapabilities dbCapabilities;
    private final JsonMapper json = JsonMapper.builder().build();

    public BulkEnrichmentWriter(
            JdbcTemplate jdbc,
            EnrichmentRunRepository runs,
            DatabaseCapabilities dbCapabilities) {
        this.jdbc = jdbc;
        this.runs = runs;
        this.dbCapabilities = dbCapabilities;
    }

    /**
     * Writes all enrichment results for a run in adaptive JDBC batches and updates
     * the run summary counts in a single transaction.
     */
    @Transactional
    public void writeAll(
            UUID runId,
            List<ReportRecordEnrichment> results,
            long matched,
            long unmatched,
            long ambiguous) {
        long started = System.nanoTime();
        EnrichmentRun run = runs.findById(runId).orElseThrow();
        if (results != null && !results.isEmpty()) {
            String table = run.getReportType() + "_enrichment_lineage";
            String versionsJson = serializeVersions(run);
            UUID batchId = run.getImportBatch().getId();
            int batchSize = dbCapabilities.getOptimalJdbcBatchSize();

            String sql = "insert into " + table + " ("
                    + "id,batch_id,run_id,finding_id,source_row_number,target_ordinal,original_target,"
                    + "target_type,target_match_status,match_reason,match_method,application_display,"
                    + "application_name_status,owner_resolution_status,application_resolution_status,"
                    + "enriched_values,candidate_details,cmdb_versions_used,created_at"
                    + ") values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

            jdbc.batchUpdate(sql, results, batchSize, (ps, r) -> {
                ps.setObject(1, r.getId());
                ps.setObject(2, batchId);
                ps.setObject(3, runId);
                ps.setObject(4, null);
                ps.setInt(5, r.getSourceRowNumber());
                ps.setInt(6, r.getTargetOrdinal());
                ps.setString(7, r.getOriginalTarget());
                ps.setString(8, r.getTargetType());
                ps.setString(9, r.getTargetMatchStatus());
                ps.setString(10, r.getMatchReason());
                ps.setString(11, r.getMatchMethod());
                ps.setString(12, r.getApplicationDisplay());
                ps.setString(13, r.getApplicationNameStatus());
                ps.setString(14, r.getOwnerResolutionStatus());
                ps.setString(15, r.getApplicationResolutionStatus());
                ps.setString(16, r.getEnrichedValuesJson());
                ps.setString(17, r.getCandidateDetailsJson());
                ps.setString(18, versionsJson);
                ps.setTimestamp(19, Timestamp.from(r.getCreatedAt()));
            });
            run.addCounts(results.size(), matched, unmatched, ambiguous);
            runs.save(run);
        }
        long durationMs = Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
        log.info("operation=enrichment.bulk_write runId={} reportType={} rows={} matched={} unmatched={} ambiguous={} batchSize={} durationMs={}",
                runId, run.getReportType(), results == null ? 0 : results.size(), matched, unmatched, ambiguous,
                dbCapabilities.getOptimalJdbcBatchSize(), durationMs);
    }

    private String serializeVersions(EnrichmentRun r) {
        try {
            return json.writeValueAsString(Map.of(
                    "server", value(r.getServerVersionId()),
                    "network", value(r.getNetworkVersionId()),
                    "gcp", value(r.getGcpVersionId()),
                    "ownerEmailMapping", value(r.getOwnerEmailMappingVersionId()),
                    "applicationInventory", value(r.getApplicationInventoryVersionId())));
        } catch (Exception e) {
            throw new IllegalStateException("Could not serialize CMDB lineage versions", e);
        }
    }

    private static String value(UUID id) {
        return id == null ? "" : id.toString();
    }
}
