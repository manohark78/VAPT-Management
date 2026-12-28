package com.company.vapt.enrichment.persistence;

import com.company.vapt.common.database.PostgresBulkCopy;
import com.company.vapt.enrichment.entity.EnrichmentRun;
import com.company.vapt.enrichment.entity.ReportRecordEnrichment;
import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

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
    private final JsonMapper json = JsonMapper.builder().build();

    public BulkEnrichmentWriter(
            JdbcTemplate jdbc,
            EnrichmentRunRepository runs) {
        this.jdbc = jdbc;
        this.runs = runs;
    }

    /**
     * Writes one enrichment page using COPY and updates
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
        if(run.getImportBatch().getStatus()==com.company.vapt.ingestion.domain.ImportStatus.CANCELLED)
            throw new IllegalStateException("Import cancelled");
        if (results != null && !results.isEmpty()) {
            String table = run.getReportType() + "_enrichment_lineage_rows";
            String versionsJson = serializeVersions(run);
            UUID batchId = run.getImportBatch().getId();
            String target = table + " ("
                    + "id,batch_id,run_id,finding_id,source_row_number,target_ordinal,original_target,"
                    + "target_type,target_match_status,match_reason,match_method,application_display,"
                    + "application_name_status,owner_resolution_status,application_resolution_status,"
                    + "enriched_values,candidate_details,cmdb_versions_used,created_at)";
            PostgresBulkCopy.write(jdbc, target, results, r -> new Object[]{
                    r.getId(), batchId, runId, null, r.getSourceRowNumber(), r.getTargetOrdinal(),
                    r.getOriginalTarget(), r.getTargetType(), r.getTargetMatchStatus(), r.getMatchReason(),
                    r.getMatchMethod(), r.getApplicationDisplay(), r.getApplicationNameStatus(),
                    r.getOwnerResolutionStatus(), r.getApplicationResolutionStatus(), r.getEnrichedValuesJson(),
                    r.getCandidateDetailsJson(), versionsJson, r.getCreatedAt()
            });
            run.addCounts(results.size(), matched, unmatched, ambiguous);
            runs.save(run);
        }
        long durationMs = Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
        log.info("operation=enrichment.bulk_write runId={} reportType={} rows={} matched={} unmatched={} ambiguous={} durationMs={}",
                runId, run.getReportType(), results == null ? 0 : results.size(), matched, unmatched, ambiguous,
                durationMs);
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
