package com.company.vapt.ingestion.service;

import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.ImportBatchStage;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.ingestion.repository.ImportBatchStageRepository;
import com.company.vapt.ingestion.repository.SourceFileRepository;
import com.company.vapt.report.repository.ReportSectionRepository;
import com.company.vapt.report.repository.ReportSectionLockRepository;

import com.company.vapt.audit.service.AuditService;
import com.company.vapt.common.exception.ResourceNotFoundException;
import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.common.observability.PerformanceTimer;
import com.company.vapt.ingestion.domain.ImportStateMachine;
import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.domain.StageStatus;
import com.company.vapt.ingestion.repository.*;
import com.company.vapt.ingestion.storage.StoredFile;
import com.company.vapt.user.domain.AppUser;
import com.company.vapt.user.repository.AppUserRepository;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.domain.ReportSectionRegistry;
import com.company.vapt.report.entity.ReportSection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Application service managing import batch lifecycles, state transitions, stage execution metrics,
 * and atomic active snapshot management.
 */
@Service
public class ImportBatchService {

    private static final Logger log = LoggerFactory.getLogger(ImportBatchService.class);
    private static final Set<String> IMPORT_STAGES = Set.of("VALIDATING", "STAGING", "ENRICHING", "RECONCILING");

    private final ImportBatchRepository importBatchRepository;
    private final ImportBatchStageRepository importBatchStageRepository;
    private final SourceFileRepository sourceFileRepository;
    private final AppUserRepository appUserRepository;
    private final ReportSectionRepository reportSectionRepository;
    private final ReportSectionLockRepository reportSectionLockRepository;
    private final ReportSectionRegistry reportSectionRegistry;
    private final ImportStateMachine stateMachine;
    private final AuditService auditService;
    private final PerformanceTimer performanceTimer;
    private final com.company.vapt.finding.repository.ReportPublication publication;
    private final ReportImportRecordRepository records;
    private final com.company.vapt.finding.repository.ReportFindingRepository reportFindings;
    private final com.company.vapt.user.service.UserScopeService userScopeService;
    private final com.company.vapt.finding.service.UniversalDashboardCache dashboards;

    public ImportBatchService(
            ImportBatchRepository importBatchRepository,
            ImportBatchStageRepository importBatchStageRepository,
            SourceFileRepository sourceFileRepository,
            AppUserRepository appUserRepository,
            ReportSectionRepository reportSectionRepository,
            ReportSectionLockRepository reportSectionLockRepository,
            ReportSectionRegistry reportSectionRegistry,
            ImportStateMachine stateMachine,
            AuditService auditService,
            PerformanceTimer performanceTimer,
            com.company.vapt.finding.repository.ReportPublication publication,
            ReportImportRecordRepository records,
            com.company.vapt.finding.repository.ReportFindingRepository reportFindings,
            com.company.vapt.user.service.UserScopeService userScopeService,
            com.company.vapt.finding.service.UniversalDashboardCache dashboards
    ) {
        this.publication = publication;
        this.records = records;
        this.reportFindings = reportFindings;
        this.userScopeService = userScopeService;
        this.dashboards = dashboards;
        this.importBatchRepository = importBatchRepository;
        this.importBatchStageRepository = importBatchStageRepository;
        this.sourceFileRepository = sourceFileRepository;
        this.appUserRepository = appUserRepository;
        this.reportSectionRepository = reportSectionRepository;
        this.reportSectionLockRepository = reportSectionLockRepository;
        this.reportSectionRegistry = reportSectionRegistry;
        this.stateMachine = stateMachine;
        this.auditService = auditService;
        this.performanceTimer = performanceTimer;
    }

    /**
     * Initializes a new import batch in RECEIVED status.
     */
    @Transactional
    public ImportBatch createBatch(ReportType sectionId, SourceFile sourceFile) {
        return createBatch(sectionId, sourceFile, null);
    }

    @Transactional
    public ImportBatch createBatch(ReportType sectionId, SourceFile sourceFile, LocalDate reportDate) {
        return createBatch(sectionId, sourceFile, reportDate, true);
    }

    @Transactional
    public ImportBatch createBatch(ReportType sectionId, SourceFile sourceFile, LocalDate reportDate, boolean completeSnapshot) {
        if (sectionId == null) {
            throw new ValidationException("Report section ID must not be null");
        }
        if (sourceFile == null) {
            throw new ValidationException("Source file must not be null");
        }

        reportSectionLockRepository.lock(sectionId.name());
        ReportSection section = reportSectionRepository.findById(sectionId.name())
                .orElseThrow(() -> new ResourceNotFoundException("ReportSection", sectionId.name()));

        Optional<ImportBatch> inProgress = importBatchRepository.findInProgressBatch(sectionId.name());
        if (inProgress.isPresent()) {
            throw new com.company.vapt.common.exception.ConflictException("IMPORT_IN_PROGRESS",
                    "Another upload is already in progress for " + sectionId.getDisplayName()
                    + ". Please wait for it to complete before uploading a new report.");
        }

        LocalDate today = com.company.vapt.common.time.TimezoneUtils.currentDate();
        LocalDate effectiveReportDate = reportDate == null ? today : reportDate;
        if (effectiveReportDate.isAfter(today))
            throw new ValidationException("Report date cannot be in the future");
        if (effectiveReportDate.isBefore(today.minusDays(90)))
            log.warn("Report date is more than 90 days old: section={} reportDate={}", sectionId.name(), effectiveReportDate);
        if (importBatchRepository.hasOlderPartial(sectionId.name(),effectiveReportDate))
            throw new ValidationException("Finalize or remove older staged files for this section first.");
        if (importBatchRepository.existsCompleteReportDate(sectionId.name(), effectiveReportDate)) {
            if (!completeSnapshot) {
                throw new ValidationException("Cannot upload a partial report after a complete report already exists for "
                        + effectiveReportDate + ". The complete report has already reconciled findings for this date.");
            }
            throw new ValidationException("A complete report already exists for " + effectiveReportDate + ".");
        }
        Optional<LocalDate> latestReportDate = importBatchRepository.findLatestCommittedReportDate(sectionId.name());
        if (latestReportDate.isPresent()) {
            long daysBehind = java.time.temporal.ChronoUnit.DAYS.between(effectiveReportDate, latestReportDate.get());
            if (daysBehind > 30 && daysBehind <= 90) {
                log.warn("operation=import.validation event=old_report_date status=WARNING reportType={} reportDate={} latestReportDate={} daysBehind={} message=Report date is significantly older than the latest committed report",
                        sectionId.name(), effectiveReportDate, latestReportDate.get(), daysBehind);
            }
        }
        if (latestReportDate.isPresent() && effectiveReportDate.isBefore(latestReportDate.get())) {
            throw new ValidationException("Reports must be uploaded in report-date order. Historical report replay is not available yet.");
        }

        // An unchanged scan is still a new observation on a later report date.
        if (sourceFileRepository.hasReportContent(sectionId, effectiveReportDate, sourceFile.getSha256Checksum())) {
            throw new ValidationException("A report upload with identical content has already been received");
        }

        // The approved schema folds source_file into the batch row; reuse its former id for API continuity.
        ImportBatch batch = new ImportBatch(sourceFile.getId(), section, sourceFile);
        batch.setReportDate(effectiveReportDate);
        batch.setCompleteSnapshot(completeSnapshot);
        String mediaType = sourceFile.getContentType();
        if (mediaType != null && !mediaType.isBlank()) {
            batch.setDiagnostics("{\"detectedContentType\":\"" + mediaType.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}");
        }
        ImportBatch saved;
        try {
            saved = importBatchRepository.save(batch);
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            String cause = ex.getMostSpecificCause() == null ? "" : ex.getMostSpecificCause().getMessage();
            if (cause != null && cause.toLowerCase(Locale.ROOT).contains("hash_lock")) {
                throw new ValidationException("A report upload with identical content has already been received");
            }
            throw ex;
        }

        recordBatchAudit(saved, "IMPORT_BATCH_CREATED",
                "section=" + sectionId.name() + ";batchId=" + saved.getId() + ";status=RECEIVED");

        log.info("Created import batch: id={}, section={}, status={}", saved.getId(), sectionId.name(), saved.getStatus());
        return saved;
    }

    /**
     * Persists upload metadata and its initial batch in one database transaction.
     * The caller owns the physical file and must delete it if this method fails,
     * including a transaction commit failure when the proxied call returns.
     */
    @Transactional
    public ImportBatch createBatch(ReportType sectionId, StoredFile storedFile) {
        return createBatch(sectionId, storedFile, null);
    }

    @Transactional
    public ImportBatch createBatch(ReportType sectionId, StoredFile storedFile, LocalDate reportDate) {
        return createBatch(sectionId, storedFile, reportDate, true);
    }

    @Transactional
    public ImportBatch createBatch(ReportType sectionId, StoredFile storedFile, LocalDate reportDate, boolean completeSnapshot) {
        if (storedFile == null) {
            throw new ValidationException("Stored file must not be null");
        }
        SourceFile savedSourceFile = sourceFileRepository.save(storedFile.toEntity());
        ImportBatch batch = createBatch(sectionId, savedSourceFile, reportDate, completeSnapshot);
        batch = importBatchRepository.save(batch);
        recordAudit(batch, resolveAuditActor(savedSourceFile.getUploadedBy()),
                "SOURCE_FILE_UPLOADED", "SOURCE_FILE", savedSourceFile.getId().toString(),
                "section=" + sectionId.name() + ";batchId=" + batch.getId()
                        + ";fileSizeBytes=" + storedFile.fileSizeBytes()
                        + ";fileType=" + storedFile.fileExtension());
        return batch;
    }

    @Transactional
    public ImportBatch markMerged(UUID batchId, UUID completeBatchId) {
        ImportBatch batch = getBatch(batchId);
        if (batch.getStatus() != ImportStatus.STAGED_PARTIAL) return batch;
        batch.markMerged();
        ImportBatch saved = importBatchRepository.save(batch);
        importBatchRepository.mergeDiagnostics(batchId, java.util.Map.of("mergedIntoBatchId", completeBatchId.toString()));
        return saved;
    }

    public List<ImportBatch> findStagedPartials(String reportType, LocalDate reportDate) {
        return importBatchRepository.findStagedPartialsByReportDate(reportType, reportDate);
    }

    public void recordMultiPartMerge(UUID completeBatchId, List<UUID> partialBatchIds, int appendedRows) {
        importBatchRepository.mergeDiagnostics(completeBatchId, java.util.Map.of(
                "multiPart", true,
                "mergedPartialBatchIds", partialBatchIds.stream().map(UUID::toString).toList(),
                "mergedPartialRows", appendedRows));
    }

    /**
     * Advances an import batch to the next permitted status.
     */
    @Transactional
    public ImportBatch transitionTo(UUID batchId, ImportStatus targetStatus) {
        ImportBatch batch = getBatch(batchId);
        stateMachine.validateTransition(batch.getStatus(), targetStatus);
        if (targetStatus == ImportStatus.STAGED_PARTIAL) batch.setCompletedAt(Instant.now());

        ImportStatus previousStatus = batch.getStatus();
        batch.setStatus(targetStatus);

        if (batch.getStartedAt() == null && targetStatus != ImportStatus.RECEIVED) {
            batch.setStartedAt(Instant.now());
        }

        ImportBatch updated = importBatchRepository.save(batch);

        if (previousStatus == ImportStatus.RECEIVED && targetStatus == ImportStatus.VALIDATING) {
            recordBatchAudit(updated, "IMPORT_PROCESSING_STARTED",
                    "section=" + updated.getReportSection().getId() + ";batchId=" + batchId
                            + ";status=" + targetStatus.name());
        }

        log.info("Batch transition: id={}, from={}, to={}", batchId, previousStatus, targetStatus);
        return updated;
    }

    @Transactional
    public ImportBatch updateImportCounts(UUID batchId, int totalRows, int acceptedRows, int rejectedRows) {
        if (totalRows < 0 || acceptedRows < 0 || rejectedRows < 0 || acceptedRows + rejectedRows > totalRows) {
            throw new ValidationException("Import row counts are invalid");
        }
        ImportBatch batch = getBatch(batchId);
        if (batch.getStatus()==ImportStatus.CANCELLED) throw new ValidationException("Cancelled");
        batch.setTotalRows(totalRows);
        batch.setRowsDone((long) acceptedRows + rejectedRows);
        batch.setAcceptedRows(acceptedRows);
        batch.setRejectedRows(rejectedRows);
        return importBatchRepository.save(batch);
    }

    /** Stores a retryable reconciliation diagnostic without failing the batch or clearing its durable inputs. */
    @Transactional
    public ImportBatch recordRetryableReconciliationFailure(UUID batchId, String diagnosticCode, String message) {
        ImportBatch batch = getBatch(batchId);
        if (batch.getStatus() != ImportStatus.RECONCILING)
            throw new ValidationException("Only a reconciling batch can be retained for retry");
        batch.setErrorMessage(message);
        batch.setErrorDetails("code=" + diagnosticCode + ";stage=RECONCILING;retryable=true");
        ImportBatch saved = importBatchRepository.save(batch);
        recordBatchAudit(saved, "FINDING_RECONCILIATION_PAUSED",
                "section=" + saved.getReportSection().getId() + ";batchId=" + batchId + ";code=" + diagnosticCode);
        return saved;
    }

    @Transactional
    public ImportBatch requireSnapshotReview(UUID batchId, long previousOpen, long candidateRows,
            long proposedClosures, double dropPercent, long additions, long reopened, long ambiguous,
            long identityConflicts, Integer firstConflictRow) {
        ImportBatch batch = getBatch(batchId);
        stateMachine.validateTransition(batch.getStatus(), ImportStatus.REVIEW_REQUIRED);
        batch.setStatus(ImportStatus.REVIEW_REQUIRED);
        batch.setErrorMessage(identityConflicts > 0
                ? identityConflicts + " identities changed target or title. Review merged row " + firstConflictRow
                    + " and verify the original files before approval."
                : "Snapshot review required before findings can be reconciled.");
        batch.setErrorDetails("code=SNAPSHOT_DROP_REVIEW_REQUIRED;stage=STAGING");
        ImportBatch saved = importBatchRepository.save(batch);
        importBatchRepository.mergeDiagnostics(batchId, java.util.Map.of("snapshotReview", java.util.Map.of(
                "previousOpenFindings", previousOpen,
                "candidateRows", candidateRows, "additions", additions, "reopened", reopened, "ambiguous", ambiguous,
                "identityConflicts", identityConflicts, "firstConflictRow", firstConflictRow == null ? 0 : firstConflictRow,
                "proposedClosures", proposedClosures,
                "dropPercent", dropPercent,
                "decision", "PENDING")));
        recordBatchAudit(saved, "SNAPSHOT_REVIEW_REQUIRED", "section=" + saved.getReportSection().getId()
                + ";batchId=" + batchId + ";previousOpen=" + previousOpen + ";candidateRows=" + candidateRows
                + ";proposedClosures=" + proposedClosures + ";identityConflicts=" + identityConflicts
                + ";dropPercent=" + String.format(Locale.ROOT, "%.2f", dropPercent));
        return saved;
    }

    @Transactional
    public ImportBatch approveSnapshotReview(UUID batchId, String actor, String reason) {
        validateSnapshotReviewReason(reason);
        ImportBatch batch = locked(batchId);
        if (batch.getStatus()!=ImportStatus.REVIEW_REQUIRED)
            throw new com.company.vapt.common.exception.ConflictException("REVIEW_DECIDED","Snapshot is no longer awaiting review.");
        stateMachine.validateTransition(batch.getStatus(), ImportStatus.ENRICHING);
        batch.setStatus(ImportStatus.ENRICHING);
        batch.setErrorMessage(null);
        batch.setErrorDetails("snapshot-review-approved");
        ImportBatch saved = importBatchRepository.save(batch);
        importBatchRepository.mergeDiagnostics(batchId, java.util.Map.of("snapshotReviewDecision", java.util.Map.of(
                "decision", "APPROVED", "actor", actor, "reason", reason, "at", Instant.now().toString())));
        recordAudit(saved,resolveAuditActor(actor),"SNAPSHOT_REVIEW_APPROVED","IMPORT_BATCH",batchId.toString(), "section=" + saved.getReportSection().getId()
                + ";batchId=" + batchId + ";reason=" + reason);
        return saved;
    }

    @Transactional
    public void startApprovedSnapshot(UUID id) {
        ImportBatch batch = locked(id);
        if (batch.getStatus() != ImportStatus.ENRICHING || !"snapshot-review-approved".equals(batch.getErrorDetails()))
            throw new ValidationException("Snapshot approval is no longer pending.");
        batch.setErrorDetails(null);
        importBatchRepository.save(batch);
    }

    @Transactional
    public ImportBatch rejectSnapshotReview(UUID batchId, String actor, String reason) {
        validateSnapshotReviewReason(reason);
        ImportBatch batch = locked(batchId);
        if (batch.getStatus()!=ImportStatus.REVIEW_REQUIRED)
            throw new com.company.vapt.common.exception.ConflictException("REVIEW_DECIDED","Snapshot is no longer awaiting review.");
        stateMachine.validateTransition(batch.getStatus(), ImportStatus.CANCELLED);
        batch.markCancelled("Complete snapshot rejected during administrator review.");
        batch.setErrorDetails("snapshot-review-rejected");
        ImportBatch saved = importBatchRepository.save(batch);
        importBatchRepository.mergeDiagnostics(batchId, java.util.Map.of("snapshotReviewDecision", java.util.Map.of(
                "decision", "REJECTED", "actor", actor, "reason", reason, "at", Instant.now().toString())));
        recordAudit(saved,resolveAuditActor(actor),"SNAPSHOT_REVIEW_REJECTED","IMPORT_BATCH",batchId.toString(), "section=" + saved.getReportSection().getId()
                + ";batchId=" + batchId + ";reason=" + reason);
        return saved;
    }

    private void validateSnapshotReviewReason(String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 500)
            throw new ValidationException("Snapshot review reason must contain 1 to 500 characters");
    }

    /**
     * Records stage execution metrics in the structured import_batch_stage table.
     */
    @Transactional
    public ImportBatchStage recordStageExecution(
            UUID batchId,
            String stageName,
            StageStatus status,
            long durationMs,
            Instant startedAt,
            Instant completedAt,
            String details
    ) {
        String canonicalStage = canonicalStage(stageName);
        StageStatus effectiveStatus = status != null ? status : StageStatus.COMPLETED;

        ImportBatch batch = getBatch(batchId);

        // Reject duplicate stage record attempts
        if (importBatchStageRepository.findByBatchIdAndStage(batchId, canonicalStage).isPresent()) {
            throw new ValidationException(String.format("Stage [%s] has already been recorded for batch [%s]", canonicalStage, batchId));
        }

        ImportBatchStage stage = new ImportBatchStage(
                batch,
                canonicalStage,
                effectiveStatus,
                durationMs,
                startedAt != null ? startedAt : Instant.now(),
                completedAt != null ? completedAt : Instant.now(),
                details
        );

        ImportBatchStage saved = importBatchStageRepository.save(stage);
        if (effectiveStatus == StageStatus.COMPLETED) {
            recordBatchAudit(batch, "IMPORT_STAGE_COMPLETED",
                    "section=" + batch.getReportSection().getId() + ";batchId=" + batchId
                            + ";stage=" + canonicalStage + ";durationMs=" + Math.max(0, durationMs));
        }
        performanceTimer.recordDuration("import.stage", canonicalStage, effectiveStatus.name(),
                java.time.Duration.ofMillis(Math.max(0, durationMs)));

        log.info("Recorded import stage: batchId={}, section={}, stage={}, status={}, durationMs={}, correlationId={}",
                batchId, batch.getReportSection().getId(), canonicalStage, effectiveStatus, durationMs,
                currentCorrelationId());
        return saved;
    }

    /**
     * Records stage completion and advances the batch to nextStatus atomically.
     */
    @Transactional
    public ImportBatch completeStage(
            UUID batchId,
            String stageName,
            ImportStatus nextStatus,
            long durationMs,
            String stageDetails
    ) {
        Instant completedAt = Instant.now();
        Instant startedAt = completedAt.minusMillis(Math.max(0, durationMs));

        recordStageExecution(batchId, stageName, StageStatus.COMPLETED, durationMs, startedAt, completedAt, stageDetails);
        return transitionTo(batchId, nextStatus);
    }

    /**
     * Marks an import batch as FAILED, preserving diagnostic error details and recording the failed stage.
     */
    @Transactional
    public ImportBatch failBatch(
            UUID batchId,
            String errorMessage,
            String errorDetails,
            String failedStageName,
            long stageDurationMs
    ) {
        ImportBatch batch = locked(batchId);
        if (batch.getStatus().isTerminal()) return batch;
        publication.discard(batch);
        String canonicalFailedStage = failedStageName == null || failedStageName.isBlank()
                ? null : canonicalStage(failedStageName);
        stateMachine.validateTransition(batch.getStatus(), ImportStatus.FAILED);

        batch.markFailed(errorMessage, errorDetails);
        ImportBatch saved = importBatchRepository.save(batch);

        if (canonicalFailedStage != null) {
            if (importBatchStageRepository.findByBatchIdAndStage(batchId, canonicalFailedStage).isEmpty()) {
                Instant completedAt = Instant.now();
                Instant startedAt = completedAt.minusMillis(Math.max(0, stageDurationMs));
                ImportBatchStage failedStage = new ImportBatchStage(
                        batch,
                        canonicalFailedStage,
                        StageStatus.FAILED,
                        stageDurationMs,
                        startedAt,
                        completedAt,
                        errorMessage
                );
                importBatchStageRepository.save(failedStage);
            }
        }

        recordBatchAudit(saved, "IMPORT_FAILED",
                "section=" + batch.getReportSection().getId() + ";batchId=" + batchId
                        + ";status=FAILED;stage=" + (canonicalFailedStage != null ? canonicalFailedStage : "IMPORT")
                        + ";diagnostic=PROCESSING_FAILED");

        if (canonicalFailedStage != null) {
            performanceTimer.recordDuration("import.stage", canonicalFailedStage, StageStatus.FAILED.name(),
                    java.time.Duration.ofMillis(Math.max(0, stageDurationMs)));
        }

        Instant operationStarted = batch.getStartedAt() != null ? batch.getStartedAt() : batch.getCreatedAt();
        performanceTimer.recordDuration("import.batch", "IMPORT", "FAILURE",
                java.time.Duration.between(operationStarted, Instant.now()).isNegative()
                        ? java.time.Duration.ZERO : java.time.Duration.between(operationStarted, Instant.now()));
        log.warn("Import batch failed: id={}, section={}, stage={}, correlationId={}", batchId,
                batch.getReportSection().getId(), canonicalFailedStage != null ? canonicalFailedStage : "IMPORT",
                currentCorrelationId());
        return saved;
    }

    private ImportBatch locked(UUID id) {
        reportSectionLockRepository.lock(getBatch(id).getReportSection().getId());
        return importBatchRepository.lockById(id).orElseThrow();
    }

    @Transactional
    public ImportBatch finalizePartials(UUID id,String actor) {
        ImportBatch selected=locked(id);
        String section=selected.getReportSection().getId();
        if (selected.getStatus()!=ImportStatus.STAGED_PARTIAL || importBatchRepository.findInProgressBatch(section).isPresent()
                || importBatchRepository.hasOlderPartial(section,selected.getReportDate())
                || importBatchRepository.existsCompleteReportDate(section,selected.getReportDate())
                || importBatchRepository.findLatestCommittedReportDate(section).filter(d -> !d.isBefore(selected.getReportDate())).isPresent())
            throw new ValidationException("Finalize the oldest pending report date after current processing finishes.");
        // Reparse the earliest retained source so duplicate precedence is independent of the clicked row.
        ImportBatch first=findStagedPartials(section,selected.getReportDate()).getFirst();
        records.deleteAllForBatch(first.getId());
        importBatchStageRepository.deleteAll(importBatchStageRepository.findByBatchIdOrderByIdAsc(first.getId()));
        first.setCompleteSnapshot(true);
        first.setStatus(ImportStatus.RECEIVED);
        first.setCompletedAt(null);
        first.setStartedAt(null);
        first.setTotalRows(0); first.setRowsDone(0); first.setAcceptedRows(0);
        recordAudit(first,resolveAuditActor(actor),"IMPORT_FINALIZED","IMPORT_BATCH",first.getId().toString(),"section="+section);
        return importBatchRepository.save(first);
    }

    @Transactional
    public ImportBatch cancelBatch(UUID id,String reason) {
        return cancelBatch(id,reason,getBatch(id).getSourceFile().getUploadedBy());
    }

    @Transactional
    public ImportBatch cancelBatch(UUID id,String reason,String actor) {
        ImportBatch b=locked(id);
        if (b.getStatus()==ImportStatus.STAGED_PARTIAL) {
            if (importBatchRepository.findInProgressBatch(b.getReportSection().getId()).isPresent())
                throw new ValidationException("Cancel the current import before removing a partial file.");
        } else stateMachine.validateTransition(b.getStatus(),ImportStatus.CANCELLED);
        publication.discard(b);
        b.markCancelled(reason);
        importBatchRepository.save(b);
        records.deleteAllForBatch(id);
        importBatchRepository.clearLineage(b);
        recordAudit(b,resolveAuditActor(actor),"IMPORT_CANCELLED","IMPORT_BATCH",id.toString(),reason);
        return b;
    }

    @Transactional
    public ImportBatch rollback(UUID id,String reason,String actor) {
        ImportBatch b=locked(id);
        String section=b.getReportSection().getId();
        if (!b.isActive() || b.getStatus()!=ImportStatus.COMMITTED || importBatchRepository.findInProgressBatch(section).isPresent())
            throw new com.company.vapt.common.exception.ConflictException("ROLLBACK_UNAVAILABLE",
                    "Only the current report can be rolled back while this section is idle.");
        UUID previous=publication.rollback(b);
        b.deactivate();
        b.setStatus(ImportStatus.ROLLED_BACK);
        b.setErrorMessage(reason);
        importBatchRepository.save(b);
        if(previous!=null) importBatchRepository.reactivate(section,previous);
        publication.refreshDashboardModels(b);
        recordAudit(b,resolveAuditActor(actor),"IMPORT_ROLLED_BACK","IMPORT_BATCH",id.toString(),"previous="+previous+" reason="+reason);
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization(){
                    public void afterCommit(){dashboards.invalidate(section);}
                });
        return b;
    }

    @Transactional
    public ImportBatch queueRetry(UUID id) {
        ImportBatch b=locked(id);
        if(b.getStatus()!=ImportStatus.RECONCILING || b.getErrorMessage()==null)
            throw new ValidationException("Only paused reconciliation can be resumed.");
        b.setErrorMessage(null);
        b.setErrorDetails("resume-requested");
        return importBatchRepository.save(b);
    }

    /**
     * Atomically commits an import batch and activates it as the authoritative snapshot for its report section.
     * Uses pessimistic write locking on the ReportSection row to prevent concurrent commit conflicts,
     * coupled with database unique constraint uq_import_batch_active_section.
     */
    @Transactional
    public ImportBatch commitAndActivate(UUID batchId) {
        ImportBatch batch = locked(batchId);
        String sectionId = batch.getReportSection().getId();

        // 1. Validate transition to COMMITTED
        stateMachine.validateTransition(batch.getStatus(), ImportStatus.COMMITTED);

        // 2. Concurrency Control: Acquire pessimistic write lock on the section row
        ReportSection section = reportSectionRepository.findById(sectionId)
                .orElseThrow(() -> new ResourceNotFoundException("ReportSection", sectionId));
        if (importBatchRepository.findLatestCommittedReportDate(sectionId).filter(d -> !d.isBefore(batch.getReportDate())).isPresent())
            throw new ValidationException("A newer report has already been published.");
        publication.publish(batch);
        // Provision in this transaction so failures roll back the candidate switch. The
        // completed reconciliation checkpoint remains available for an administrator retry.
        try {
            userScopeService.provisionMappedOwnerUsers(
                    reportFindings.findMappedOwnerEmails(ReportType.valueOf(sectionId), batchId));
        } catch (RuntimeException failure) {
            throw new ImportProcessingException("RECONCILING","OWNER_PROVISIONING_FAILED",
                    "Owner account provisioning failed. The previous report remains active. Resolve the account issue and retry publication.",failure);
        }
        for (ImportBatch partial : findStagedPartials(sectionId,batch.getReportDate())) {
            markMerged(partial.getId(),batchId);
            records.deleteAllForBatch(partial.getId());
        }
        records.deleteAllForBatch(batchId);

        // 3. Atomically deactivate previous active batch for this section
        int deactivated = importBatchRepository.deactivateActiveBatchForSection(section.getId());
        if (deactivated > 0) {
            log.info("Deactivated {} previous active batch(es) for section {}", deactivated, section.getId());
        }

        // 4. Mark the new batch committed and active
        batch.markCommittedAndActive();
        ImportBatch committed = importBatchRepository.saveAndFlush(batch);
        publication.refreshDashboardModels(committed);

        recordBatchAudit(committed, "IMPORT_COMMITTED_AND_ACTIVATED",
                "section=" + section.getId() + ";batchId=" + batchId + ";status=COMMITTED;active=true");

        Instant operationStarted = batch.getStartedAt() != null ? batch.getStartedAt() : batch.getCreatedAt();
        java.time.Duration operationDuration = java.time.Duration.between(operationStarted, Instant.now());
        performanceTimer.recordDuration("import.batch", "IMPORT", "SUCCESS",
                operationDuration.isNegative() ? java.time.Duration.ZERO : operationDuration);

        log.info("Committed and activated batch: id={}, section={}", batchId, section.getId());
        return committed;
    }

    @Transactional(readOnly = true)
    public ImportBatch getBatch(UUID batchId) {
        if (batchId == null) {
            throw new ValidationException("Batch ID must not be null");
        }
        // DTOs are mapped after this service transaction closes (Open Session in View is disabled).
        // Load the to-one metadata associations required by the public batch DTO explicitly.
        return importBatchRepository.findDtoById(batchId)
                .orElseThrow(() -> new ResourceNotFoundException("ImportBatch", batchId.toString()));
    }

    @Transactional(readOnly = true)
    public Optional<ImportBatch> getActiveBatch(ReportType sectionId) {
        if (sectionId == null) {
            throw new ValidationException("Report section ID must not be null");
        }
        return importBatchRepository.findByReportTypeAndActiveTrue(sectionId.name());
    }

    @Transactional(readOnly = true)
    public List<ImportBatch> getCommittedVersions(ReportType sectionId) {
        if (sectionId == null) throw new ValidationException("Report section ID must not be null");
        return importBatchRepository.findByReportTypeAndStatusOrderByReportDateAsc(
                sectionId.name(), ImportStatus.COMMITTED);
    }

    @Transactional(readOnly = true)
    public List<ImportBatchStage> getBatchStages(UUID batchId) {
        if (batchId == null) {
            throw new ValidationException("Batch ID must not be null");
        }
        return importBatchStageRepository.findByBatchIdOrderByIdAsc(batchId);
    }

    private String canonicalStage(String stageName) {
        if (stageName == null || stageName.isBlank()) {
            throw new ValidationException("Stage name must not be empty");
        }
        String canonical = stageName.trim().toUpperCase(Locale.ROOT);
        if (!IMPORT_STAGES.contains(canonical)) {
            throw new ValidationException("Unknown import stage");
        }
        return canonical;
    }

    private void recordBatchAudit(ImportBatch batch, String action, String details) {
        AuditActor actor = resolveAuditActor(batch.getSourceFile().getUploadedBy());
        recordAudit(batch, actor, action, "IMPORT_BATCH", batch.getId().toString(), details);
    }

    private void recordAudit(ImportBatch batch, AuditActor actor, String action,
                             String targetType, String targetId, String details) {
        auditService.recordInWorkflowTransaction(actor.id(), actor.type(), action,
                targetType, targetId, details);
    }

    private AuditActor resolveAuditActor(String uploadedBy) {
        if (uploadedBy != null && !uploadedBy.isBlank()) {
            Optional<AppUser> user = appUserRepository.findByEmail(uploadedBy.trim().toLowerCase(Locale.ROOT));
            if (user.isPresent()) {
                return new AuditActor(String.valueOf(user.get().getId()), user.get().getRole());
            }
        }
        return new AuditActor("SYSTEM", "SYSTEM");
    }

    private String currentCorrelationId() {
        String id = org.slf4j.MDC.get(com.company.vapt.common.logging.CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return id != null ? id : "SYSTEM";
    }

    private record AuditActor(String id, String type) { }
}

