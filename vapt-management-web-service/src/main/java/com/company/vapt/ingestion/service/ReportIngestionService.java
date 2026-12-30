package com.company.vapt.ingestion.service;

import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.finding.entity.Finding;
import com.company.vapt.ingestion.entity.SourceFile;

import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.domain.StageStatus;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.storage.FileStorageService;
import com.company.vapt.ingestion.storage.StoredFile;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.enrichment.service.ReportToCmdbEnrichmentService;
import com.company.vapt.finding.service.FindingReconciliationService;
import com.company.vapt.finding.repository.ReportFindingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import com.company.vapt.common.logging.SanitizedLogException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Orchestrates parsing, bounded persistence, and the existing atomic import activation. */
@Service
public class ReportIngestionService {

    private static final Logger log = LoggerFactory.getLogger(ReportIngestionService.class);
    private static final int CHUNK_SIZE = 2000;
    private static final int PROGRESS_ROW_INTERVAL = 5000;
    private static final long PROGRESS_TIME_INTERVAL_NANOS = java.time.Duration.ofSeconds(1).toNanos();

    private final ImportBatchService importBatchService;
    private final ReportRecordPersistenceService recordPersistenceService;
    private final ReportFileParser parser;
    private final FileStorageService fileStorageService;
    private final ReportToCmdbEnrichmentService enrichmentService;
    private final FindingReconciliationService reconciliationService;
    private final ReportFindingRepository reportFindings;
    @Value("${vapt.import.snapshot-review.enabled:true}")
    private boolean snapshotReviewEnabled;
    @Value("${vapt.import.snapshot-review.minimum-previous-open:100}")
    private long snapshotReviewMinimumPreviousOpen;
    @Value("${vapt.import.snapshot-review.maximum-drop-percent:30}")
    private double snapshotReviewMaximumDropPercent;
    @Value("${vapt.import.snapshot-review.minimum-proposed-closures:50}")
    private long snapshotReviewMinimumProposedClosures;

    public ReportIngestionService(ImportBatchService importBatchService,
                                  ReportRecordPersistenceService recordPersistenceService,
                                  ReportFileParser parser,
                                  FileStorageService fileStorageService,
                                  ReportToCmdbEnrichmentService enrichmentService,
                                  FindingReconciliationService reconciliationService,
                                  ReportFindingRepository reportFindings) {
        this.importBatchService = importBatchService;
        this.recordPersistenceService = recordPersistenceService;
        this.parser = parser;
        this.fileStorageService = fileStorageService;
        this.enrichmentService = enrichmentService;
        this.reconciliationService = reconciliationService;
        this.reportFindings = reportFindings;
    }

    public ImportBatch process(ImportBatch createdBatch, StoredFile sourceFile) {
        UUID batchId = createdBatch.getId();
        ReportType sectionId = ReportType.valueOf(createdBatch.getReportSection().getId());
        java.util.concurrent.atomic.AtomicReference<String> failedStage = new java.util.concurrent.atomic.AtomicReference<>("VALIDATING");
        Instant validationStarted = Instant.now();
        java.util.concurrent.atomic.AtomicReference<Instant> stageStarted = new java.util.concurrent.atomic.AtomicReference<>(validationStarted);
        java.util.concurrent.atomic.AtomicLong stageStartedNanos = new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
        String previousBatchId = MDC.get("batchId");
        String previousReportType = MDC.get("reportType");
        MDC.put("batchId", batchId.toString());
        MDC.put("reportType", sectionId.name());
        Counters counters = new Counters();
        List<ReportRecordPersistenceService.SourceRow> chunk = new ArrayList<>(CHUNK_SIZE);
        try {
            if (createdBatch.getStatus() == ImportStatus.RECEIVED) {
                importBatchService.transitionTo(batchId, ImportStatus.VALIDATING);
            }
            parser.parse(sectionId, sourceFile.storagePath(), sourceFile.fileExtension(),
                    ignored -> {
                        complete(batchId, "VALIDATING", ImportStatus.STAGING, stageStartedNanos.get(),
                                "File format and report identity header validated");
                        failedStage.set("STAGING");
                        stageStarted.set(Instant.now());
                        stageStartedNanos.set(System.nanoTime());
                    },
                    () -> counters.total++,
                    row -> {
                        chunk.add(row);
                        if (chunk.size() == CHUNK_SIZE) flush(batchId, sectionId, chunk, counters);
                    });

            failedStage.set("STAGING");
            flush(batchId, sectionId, chunk, counters);
            persistProgress(batchId, counters.total, counters.accepted,
                    Math.max(0, counters.total - counters.accepted), counters, true);
            if (counters.total == 0) {
                throw new ImportProcessingException("STAGING", "NO_DATA_ROWS", "The report contains no non-empty data rows.");
            }
            int duplicateRows = recordPersistenceService.scrubDuplicateRows(batchId);
            if (duplicateRows > 0) log.info("operation=report.validation event=duplicate_identity_rows status=RECORDED batchId={} reportType={} outcome=DUPLICATE_UID rows={} sourcePayloadStored=false",
                    batchId, sectionId, duplicateRows);
            if (!createdBatch.isCompleteSnapshot()) {
                log.info("operation=report.staging event=completed status=WAITING_FOR_COMPLETE batchId={} reportType={} reportDate={} acceptedRows={}",
                        batchId, sectionId, createdBatch.getReportDate(), counters.accepted);
                complete(batchId, "STAGING", ImportStatus.STAGED_PARTIAL, stageStartedNanos.get(),
                        "Partial report staged; findings remain unchanged until a complete report is uploaded");
                return importBatchService.getBatch(batchId);
            }

            List<ImportBatch> stagedPartials = importBatchService.findStagedPartials(sectionId.name(), createdBatch.getReportDate());
            List<UUID> partialIds = stagedPartials.stream().map(ImportBatch::getId).toList();
            int baseTotalRows = counters.total;
            int baseAcceptedRows = counters.accepted;
            int appendedRows = recordPersistenceService.appendPartialBatches(batchId, partialIds,
                    appended -> persistProgress(batchId, baseTotalRows + appended,
                            baseAcceptedRows + appended, 0, counters, false));
            counters.total += appendedRows;
            counters.accepted += appendedRows;
            importBatchService.updateImportCounts(batchId, counters.total, counters.accepted, 0);
            if (counters.accepted == 0) {
                throw new ImportProcessingException("STAGING", "NO_ACCEPTED_ROWS", "The complete report and its staged partials contain no accepted rows.");
            }
            if (!partialIds.isEmpty()) {
                importBatchService.recordMultiPartMerge(batchId, partialIds, appendedRows);
                log.info("operation=report.multipart event=merged status=STARTED batchId={} reportType={} reportDate={} partialBatches={} appendedRows={}",
                        batchId, sectionId, createdBatch.getReportDate(), partialIds.size(), appendedRows);
            }
            var impact = reportFindings.impact(sectionId, batchId, partialIds);
            long previousOpen=impact.previous();
            long proposedClosures=impact.closures();
            double dropPercent=previousOpen==0 ? 0 : proposedClosures*100d/previousOpen;
            if (proposedClosures > 0 && impact.ambiguous() >= counters.accepted) {
                throw new ImportProcessingException("STAGING", "NO_RELIABLE_IDENTITIES",
                        "All incoming identities are missing or duplicated. Correct the file before closing prior findings.");
            }
            // Turning off volume thresholds must not allow a changed asset or broken key to close findings silently.
            boolean unsafeIdentity = impact.identityConflicts()>0 || (proposedClosures>0 && impact.ambiguous()>0);
            if (unsafeIdentity || snapshotReviewEnabled && (impact.ambiguous()>0 || dropPercent>=snapshotReviewMaximumDropPercent
                    || proposedClosures>=snapshotReviewMinimumProposedClosures
                    || (previousOpen<snapshotReviewMinimumPreviousOpen && proposedClosures>0))) {
                log.warn("operation=import.snapshot_review event=required status=REVIEW_REQUIRED batchId={} reportType={} previousOpen={} candidateRows={} proposedClosures={} dropPercent={}",
                        batchId, sectionId, previousOpen, counters.accepted, proposedClosures,
                        String.format(java.util.Locale.ROOT, "%.2f", dropPercent));
                return importBatchService.requireSnapshotReview(batchId, previousOpen, counters.accepted,
                        proposedClosures, dropPercent, impact.additions(), impact.reopened(), impact.ambiguous(),
                        impact.identityConflicts(), impact.firstConflictRow());
            }
            log.info("operation=report.validation event=completed status=SUCCESS batchId={} reportType={} rowsParsed={} validRows={} rejectedRows={} skippedRows={}",
                    batchId, sectionId, counters.total, counters.accepted,
                    Math.max(0, counters.total - counters.accepted), 0);
            log.info("operation=report.staging.persistence event=completed status=SUCCESS batchId={} reportType={} rows={} chunks={} rowPreparationMs={} copyMs={}",
                    batchId, sectionId, counters.persistedRows, counters.persistenceChunks,
                    counters.rowPreparationNanos / 1_000_000L, counters.jdbcBatchNanos / 1_000_000L);
            complete(batchId, "STAGING", ImportStatus.ENRICHING, stageStartedNanos.get(),
                    "Validated source rows persisted in bounded batches");
            return enrichReconcileAndPublish(batchId, sectionId, createdBatch.getSourceFile().getUploadedBy());
        } catch (Exception e) {
            var current = importBatchService.getBatch(batchId);
            if(current.getStatus().isTerminal()) return current;
            failedStage.set(current.getStatus().name());
            String safeMessage = safeMessage(e);
            String diagnosticCode = e instanceof ImportProcessingException p ? p.getDiagnosticCode() : "PROCESSING_FAILED";
            String stage = e instanceof ImportProcessingException p ? p.getStage() : failedStage.get();
            Throwable rootCause = rootCause(e);
            String dependency = "CMDB_VERSION_MISSING".equals(diagnosticCode)
                    ? safeMissingDatasetNames(e.getMessage())
                    : "ENRICHING".equals(stage) ? "CMDB_ENRICHMENT" : "REPORT_IMPORT";
            log.error("Report import pipeline failed: batchId={} section={} stage={} diagnosticCode={} "
                            + "dependency={} failureType={} rootType={} correlationId={} rowsParsed={} validRows={} rejectedRows={}",
                    batchId, sectionId.name(), stage, diagnosticCode, dependency,
                    e.getClass().getSimpleName(), rootCause.getClass().getSimpleName(), correlationId(),
                    counters.total, counters.accepted, Math.max(0, counters.total - counters.accepted));
            if ("RECONCILING".equals(stage)) {
                String retryMessage = "OWNER_PROVISIONING_FAILED".equals(diagnosticCode) ? e.getMessage()
                        : "Reconciliation paused at a saved checkpoint. The previous active report and staged rows are retained; an administrator can resume this import.";
                return importBatchService.recordRetryableReconciliationFailure(batchId, diagnosticCode, retryMessage);
            }
            try {
                recordPersistenceService.deleteBatchRows(batchId);
            } catch (Exception cleanupFailure) {
                log.error("operation=import.cleanup event=completed status=FAILED batchId={} reportType={} correlationId={} errorType={}",
                        batchId, sectionId.name(), correlationId(), cleanupFailure.getClass().getSimpleName(),
                        SanitizedLogException.from(cleanupFailure));
                safeMessage = "The import failed and staged rows could not be fully removed. Contact an administrator with the correlation ID.";
                diagnosticCode = "STAGING_CLEANUP_FAILED";
            }
            importBatchService.updateImportCounts(batchId, counters.total,
                    Math.min(counters.accepted, counters.total), counters.total > counters.accepted ? counters.total - counters.accepted : 0);
            long durationMs = elapsedMillis(stageStartedNanos.get());
            return importBatchService.failBatch(batchId, safeMessage,
                    "code=" + diagnosticCode + ";stage=" + stage,
                    stage, durationMs);
        } finally {
            restoreMdc("batchId", previousBatchId);
            restoreMdc("reportType", previousReportType);
        }
    }

    public ImportBatch resumeApprovedSnapshot(UUID batchId) {
        ImportBatch batch = importBatchService.getBatch(batchId);
        if (batch.getStatus() != ImportStatus.ENRICHING || !"snapshot-review-approved".equals(batch.getErrorDetails()))
            throw new ImportProcessingException("ENRICHING", "SNAPSHOT_REVIEW_NOT_APPROVED", "This snapshot is not approved for processing.");
        try {
            importBatchService.startApprovedSnapshot(batchId);
            return enrichReconcileAndPublish(batchId, ReportType.valueOf(batch.getReportSection().getId()),
                    batch.getSourceFile().getUploadedBy());
        } catch (Exception failure) {
            var current=importBatchService.getBatch(batchId);
            if(current.getStatus().isTerminal()) return current;
            String code = failure instanceof ImportProcessingException p ? p.getDiagnosticCode() : "PROCESSING_FAILED";
            String stage = failure instanceof ImportProcessingException p ? p.getStage() : current.getStatus().name();
            if ("RECONCILING".equals(stage))
                return importBatchService.recordRetryableReconciliationFailure(batchId, code,
                        "Reconciliation paused at a saved checkpoint. The previous active report remains unchanged; retry will resume from the last committed chunk.");
            return importBatchService.failBatch(batchId, safeMessage(failure), "code=" + code + ";stage=" + stage, stage, 0);
        }
    }

    public void discardRejectedSnapshot(UUID batchId) {
        ImportBatch batch = importBatchService.getBatch(batchId);
        if (batch.getStatus() != ImportStatus.CANCELLED || !"snapshot-review-rejected".equals(batch.getErrorDetails()))
            throw new ImportProcessingException("STAGING", "SNAPSHOT_NOT_REJECTED", "This staged snapshot was not rejected.");
        recordPersistenceService.deleteBatchRows(batchId);
    }

    private ImportBatch enrichReconcileAndPublish(UUID batchId, ReportType sectionId, String actor) {
        Instant stageStarted = Instant.now();
        long stageStartedNanos = System.nanoTime();
        var run = enrichmentService.enrichNewImport(batchId, sectionId.name(), actor);
        complete(batchId, "ENRICHING", ImportStatus.RECONCILING, stageStartedNanos,
                "Enriched " + run.getProcessedRows() + " report records using pinned CMDB versions "
                        + run.getServerVersionId() + "," + run.getOwnerEmailMappingVersionId() + "," + run.getApplicationInventoryVersionId());

        stageStarted = Instant.now();
        stageStartedNanos = System.nanoTime();
        var published = reconciliationService.reconcileAndActivate(batchId, sectionId.name(), actor);
        var result = published.result();
        importBatchService.recordStageExecution(batchId, "RECONCILING", StageStatus.COMPLETED,
                elapsedMillis(stageStartedNanos), stageStarted, Instant.now(),
                "identity=" + (sectionId == ReportType.appsec_findings_pt ? "Record Id" : "UID")
                        + ";processed=" + result.processedRows() + ";baseline=" + result.baselineFindings()
                        + ";new=" + result.newFindings() + ";existingOpen=" + result.existingOpen()
                        + ";unmatchedIdentity=" + result.unmatchedIdentity());
        return published.batch();
    }

    public ImportBatch resumeReconciliation(UUID batchId) {
        ImportBatch batch = importBatchService.getBatch(batchId);
        if (batch.getStatus() != ImportStatus.RECONCILING)
            throw new ImportProcessingException("RECONCILING", "BATCH_NOT_RETRYABLE",
                    "Only an import retained at reconciliation can be resumed.");
        Instant started = Instant.now();
        try {
            var published = reconciliationService.resumeAndActivate(batchId);
            var result = published.result();
            boolean stageRecorded = importBatchService.getBatchStages(batchId).stream()
                    .anyMatch(stage -> "RECONCILING".equals(stage.getStage()));
            if (!stageRecorded) {
                long duration = Math.max(0, Duration.between(started, Instant.now()).toMillis());
                importBatchService.recordStageExecution(batchId, "RECONCILING", StageStatus.COMPLETED,
                        duration, started, Instant.now(), "resumed=true;processed=" + result.processedRows()
                                + ";baseline=" + result.baselineFindings() + ";new=" + result.newFindings()
                                + ";carried=" + result.existingOpen() + ";reopened=" + result.reopened());
            }
            return published.batch();
        } catch (ImportProcessingException failure) {
            return importBatchService.recordRetryableReconciliationFailure(batchId,
                    failure.getDiagnosticCode(), failure.getMessage());
        }
    }

    private void flush(UUID batchId, ReportType sectionId,
                       List<ReportRecordPersistenceService.SourceRow> chunk, Counters counters) {
        if (chunk.isEmpty()) return;
        try {
            if (sectionId == ReportType.appsec_findings_pt) {
                java.util.Set<String> chunkIdentities = new java.util.HashSet<>();
                for (ReportRecordPersistenceService.SourceRow row : chunk) {
                    if (!chunkIdentities.add(row.identity())) {
                        throw new ImportProcessingException("STAGING", "DUPLICATE_IDENTITY",
                                "Row " + row.rowNumber() + " duplicates a Record Id in this report.");
                    }
                }
                if (recordPersistenceService.appSecIdentityAlreadyExists(
                        batchId, chunkIdentities)) {
                    throw new ImportProcessingException("STAGING", "DUPLICATE_IDENTITY",
                            "A row duplicates a Record Id from an earlier import chunk.");
                }
            }
            ReportRecordPersistenceService.ChunkWriteStats writeStats =
                    recordPersistenceService.saveChunk(batchId, List.copyOf(chunk));
            if (writeStats != null) {
                counters.persistedRows += writeStats.rows();
                counters.persistenceChunks++;
                counters.rowPreparationNanos += writeStats.rowPreparationNanos();
                counters.jdbcBatchNanos += writeStats.jdbcBatchNanos();
            }
            int accepted = counters.accepted + chunk.size();
            counters.accepted = accepted;
            persistProgress(batchId, counters.total, counters.accepted,
                    Math.max(0, counters.total - counters.accepted), counters, false);
            chunk.clear();
        } catch (ImportProcessingException e) {
            throw e;
        } catch (DataIntegrityViolationException e) {
            int first = chunk.get(0).rowNumber();
            int last = chunk.get(chunk.size() - 1).rowNumber();
            throw new ImportProcessingException("STAGING", "DUPLICATE_IDENTITY",
                    "Rows " + first + "–" + last + " contain a duplicate UID or Record Id.", e);
        }
    }

    private void persistProgress(UUID batchId, int totalRows, int acceptedRows, int rejectedRows,
                                 Counters counters, boolean force) {
        long now = System.nanoTime();
        if (!force && acceptedRows - counters.lastProgressRows < PROGRESS_ROW_INTERVAL
                && now - counters.lastProgressNanos < PROGRESS_TIME_INTERVAL_NANOS) return;
        importBatchService.updateImportCounts(batchId, totalRows, acceptedRows, rejectedRows);
        counters.lastProgressRows = acceptedRows;
        counters.lastProgressNanos = now;
    }

    private void complete(UUID batchId, String stage, ImportStatus next, long startedNanos, String details) {
        long duration = elapsedMillis(startedNanos);
        importBatchService.completeStage(batchId, stage, next, duration, details);
    }

    private long elapsedMillis(long startedNanos) {
        return Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    private String safeMessage(Exception e) {
        if (e instanceof ImportProcessingException) return e.getMessage();
        return "The report import failed while processing. No rows were activated.";
    }

    private Throwable rootCause(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root;
    }

    private String safeMissingDatasetNames(String message) {
        String prefix = "Active CMDB version is missing or not ready for datasets: ";
        if (message == null || !message.startsWith(prefix)) return "ACTIVE_CMDB_VERSION";
        String names = message.substring(prefix.length());
        return names.matches("[A-Z_,]+") ? names : "ACTIVE_CMDB_VERSION";
    }

    private String correlationId() {
        String id = org.slf4j.MDC.get(com.company.vapt.common.logging.CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return id != null ? id : "SYSTEM";
    }

    private void restoreMdc(String key, String value) {
        if (value == null) MDC.remove(key); else MDC.put(key, value);
    }

    private static final class Counters {
        int total;
        int accepted;
        long persistedRows;
        long persistenceChunks;
        long rowPreparationNanos;
        long jdbcBatchNanos;
        int lastProgressRows;
        long lastProgressNanos;
    }
}

