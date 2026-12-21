package com.company.vapt.ingestion.controller;

import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.ImportBatchStage;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.ingestion.repository.ImportBatchStageRepository;
import com.company.vapt.user.service.UserScopeService;

import com.company.vapt.common.response.ApiResponse;
import com.company.vapt.common.response.PageResponse;
import com.company.vapt.common.exception.ApiError;
import com.company.vapt.common.exception.ResourceNotFoundException;
import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.common.time.TimezoneUtils;
import com.company.vapt.common.observability.PerformanceTimer;
import com.company.vapt.ingestion.dto.response.ImportBatchDetailDto;
import com.company.vapt.ingestion.dto.response.ImportBatchDto;
import com.company.vapt.ingestion.dto.response.ImportProgressDto;
import com.company.vapt.ingestion.service.ImportBatchService;
import com.company.vapt.ingestion.service.ReportIngestionService;
import com.company.vapt.ingestion.service.ImportConcurrencyLimiter;
import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
import com.company.vapt.finding.repository.FindingReconciliationRunRepository;
import com.company.vapt.enrichment.entity.EnrichmentRun;
import com.company.vapt.finding.entity.FindingReconciliationRun;
import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.repository.*;
import com.company.vapt.ingestion.storage.FileStorageService;
import com.company.vapt.ingestion.storage.StorageException;
import com.company.vapt.ingestion.storage.StoredFile;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.domain.ReportSectionRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.company.vapt.common.logging.SanitizedLogException;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * REST endpoints for import batch operations within a report section.
 *
 * Base path: /api/reports/{reportType}/imports
 *
 * Authorization: ADMIN only. USER access remains closed until a report-section
 * grant model is defined; UserScopeService currently covers assets/applications only.
 */
@RestController
@RequestMapping("/api/reports/{reportType}/imports")
@PreAuthorize("hasRole('ADMIN')")
public class ImportController {

    private static final Logger log = LoggerFactory.getLogger(ImportController.class);

    private static final int MAX_PAGE_SIZE = 100;

    private final FileStorageService fileStorageService;
    private final ImportBatchService importBatchService;
    private final PerformanceTimer performanceTimer;
    private final ImportBatchRepository importBatchRepository;
    private final ImportBatchStageRepository importBatchStageRepository;
    private final ReportSectionRegistry reportSectionRegistry;
    private final ReportIngestionService reportIngestionService;
    private final ImportConcurrencyLimiter importConcurrencyLimiter;
    private final EnrichmentRunRepository enrichmentRunRepository;
    private final FindingReconciliationRunRepository findingReconciliationRunRepository;

    public ImportController(
            FileStorageService fileStorageService,
            ImportBatchService importBatchService,
            PerformanceTimer performanceTimer,
            ImportBatchRepository importBatchRepository,
            ImportBatchStageRepository importBatchStageRepository,
            ReportSectionRegistry reportSectionRegistry,
            ReportIngestionService reportIngestionService,
            ImportConcurrencyLimiter importConcurrencyLimiter,
            EnrichmentRunRepository enrichmentRunRepository,
            FindingReconciliationRunRepository findingReconciliationRunRepository) {
        this.fileStorageService = fileStorageService;
        this.importBatchService = importBatchService;
        this.performanceTimer = performanceTimer;
        this.importBatchRepository = importBatchRepository;
        this.importBatchStageRepository = importBatchStageRepository;
        this.reportSectionRegistry = reportSectionRegistry;
        this.reportIngestionService = reportIngestionService;
        this.importConcurrencyLimiter = importConcurrencyLimiter;
        this.enrichmentRunRepository = enrichmentRunRepository;
        this.findingReconciliationRunRepository = findingReconciliationRunRepository;
    }

    // -------------------------------------------------------------------------
    // POST /api/reports/{reportType}/imports
    // Admin only: upload a source file and initialize a new import batch.
    // -------------------------------------------------------------------------

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<ImportBatchDto>> uploadImport(
            @PathVariable("reportType") String sectionId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "reportDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate reportDate,
            // Preserve older API clients as complete snapshots. The current UI sends an explicit checkbox value.
            @RequestParam(value = "completeSnapshot", required = false, defaultValue = "true") boolean completeSnapshot,
            Authentication authentication) {

        Instant startedAt = Instant.now();
        String result = "FAILURE";
        ReportType reportType = reportSectionRegistry.resolve(sectionId);
        if (!importConcurrencyLimiter.tryAcquire(reportType.getDisplayName())) {
            performanceTimer.recordDuration("import.upload", "UPLOAD", result, Duration.between(startedAt, Instant.now()));
            String activeReport = importConcurrencyLimiter.activeReportName();
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    (activeReport == null ? "Another report" : activeReport)
                            + " is currently importing. Wait for it to finish before starting another report.");
        }
        try {
            LocalDate today = TimezoneUtils.currentDate();
            if (reportDate != null && reportDate.isAfter(today)) throw new ValidationException("Report date cannot be in the future");
            LocalDate effectiveReportDate = reportDate == null ? today : reportDate;
            if (importBatchRepository.existsCompleteReportDate(reportType.name(), effectiveReportDate)) {
                if (!completeSnapshot) {
                    throw new ValidationException("Cannot upload a partial report after a complete report already exists for "
                            + effectiveReportDate + ". The complete report has already reconciled findings for this date.");
                }
                throw new ValidationException("A complete report already exists for " + effectiveReportDate + ".");
            }
            if (effectiveReportDate.isBefore(today.minusDays(90))) {
                log.warn("Report date is more than 90 days old: section={} reportDate={}",
                        reportType.name(), effectiveReportDate);
            }
            var latestReportDate = importBatchRepository.findLatestCommittedReportDate(reportType.name());
            if (latestReportDate.isPresent()) {
                long daysBehind = java.time.temporal.ChronoUnit.DAYS.between(effectiveReportDate, latestReportDate.get());
                if (daysBehind > 30 && daysBehind <= 90) {
                    log.warn("operation=import.validation event=old_report_date status=WARNING reportType={} reportDate={} latestReportDate={} daysBehind={} message=Historical report-date ordering still applies",
                            reportType.name(), effectiveReportDate, latestReportDate.get(), daysBehind);
                }
            }
            if (latestReportDate.isPresent() && effectiveReportDate.isBefore(latestReportDate.get())) {
                throw new ValidationException("Reports must be uploaded in report-date order. Historical report replay is not available yet.");
            }
            ResponseEntity<ApiResponse<ImportBatchDto>> response = uploadImportInternal(sectionId, file,
                    effectiveReportDate, completeSnapshot, authentication);
            ImportBatchDto uploadedBatch = response.getBody() != null ? response.getBody().getData() : null;
            if (uploadedBatch != null && "FAILED".equals(uploadedBatch.status())) {
                result = "FAILURE";
                String correlationId = correlationId();
                String code = diagnosticCode(uploadedBatch);
                ApiError error = ApiError.of(code, uploadedBatch.errorMessage(), correlationId,
                        List.of("batchId=" + uploadedBatch.id(), "batchStatus=FAILED"));
                return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                        .body(ApiResponse.failed(uploadedBatch, error, correlationId));
            }
            result = "SUCCESS";
            return response;
        } finally {
            importConcurrencyLimiter.release();
            Duration duration = Duration.between(startedAt, Instant.now());
            performanceTimer.recordDuration("import.upload", "UPLOAD", result,
                    duration.isNegative() ? Duration.ZERO : duration);
        }
    }

    private ResponseEntity<ApiResponse<ImportBatchDto>> uploadImportInternal(
            String sectionId, MultipartFile file, LocalDate reportDate, boolean completeSnapshot, Authentication authentication) {

        String correlationId = correlationId();

        // Validate section identifier
        ReportType resolvedSectionId = reportSectionRegistry.resolve(sectionId);

        // Basic file presence check
        if (file == null || file.isEmpty()) {
            throw new ValidationException("Uploaded file must not be empty");
        }

        String uploadedBy = authentication != null ? authentication.getName() : "UNKNOWN";
        String originalFilename = file.getOriginalFilename() != null
                ? file.getOriginalFilename() : "unknown";
        String contentType = file.getContentType() != null
                ? file.getContentType() : "application/octet-stream";

        log.info("Upload started: section={}, sizeBytes={}, correlationId={}",
                resolvedSectionId.name(), file.getSize(), correlationId);

        // 1. Stream file to disk storage (validates extension, magic bytes, size)
        StoredFile storedFile;
        try {
            storedFile = fileStorageService.store(
                    resolvedSectionId,
                    file.getInputStream(),
                    originalFilename,
                    contentType,
                    uploadedBy
            );
        } catch (IOException e) {
            log.error("operation=upload.storage event=completed status=FAILED reportType={} correlationId={} errorType={}",
                    resolvedSectionId.name(), correlationId, e.getClass().getSimpleName(), SanitizedLogException.from(e));
            throw new StorageException("Failed to read uploaded file stream");
        }

        // 2. Persist SourceFile metadata (storage path stored internally, never returned)
        // Persist source-file metadata and the initial batch atomically. The service
        // transaction has completed (including commit) before this call returns.
        ImportBatch batch;
        try {
            batch = importBatchService.createBatch(resolvedSectionId, storedFile, reportDate, completeSnapshot);
        } catch (Exception e) {
            // Database work rolled back; remove the physical file to avoid an orphan.
            log.error("operation=upload.batch_creation event=completed status=FAILED reportType={} correlationId={} errorType={}",
                    resolvedSectionId.name(), correlationId, e.getClass().getSimpleName(), SanitizedLogException.from(e));
            try {
                fileStorageService.delete(storedFile.storagePath());
            } catch (RuntimeException cleanupFailure) {
                e.addSuppressed(cleanupFailure);
                log.error("operation=upload.storage_cleanup event=completed status=FAILED reportType={} correlationId={} errorType={}",
                        resolvedSectionId.name(), correlationId, cleanupFailure.getClass().getSimpleName(),
                        SanitizedLogException.from(cleanupFailure));
            }
            throw e;
        }

        log.info("Import batch created: id={}, section={}, correlationId={}",
                batch.getId(), resolvedSectionId.name(), correlationId);

        // Parsing and row writes are streamed/chunked; activation happens only after full validation.
        batch = reportIngestionService.process(batch, storedFile);

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(ImportBatchDto.from(batch), correlationId));
    }

    // -------------------------------------------------------------------------
    // GET /api/reports/{reportType}/imports
    // Paginated import history for a section.
    // -------------------------------------------------------------------------

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<ImportBatchDto>>> listImports(
            @PathVariable("reportType") String sectionId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "false") boolean completeOnly) {

        String correlationId = correlationId();

        // Validate section
        ReportType resolvedSectionId = reportSectionRegistry.resolve(sectionId);

        // Clamp page size
        int clampedSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        Pageable pageable = PageRequest.of(Math.max(0, page), clampedSize);

        Page<ImportBatch> batchPage;
        ImportStatus importStatus = status == null || status.isBlank() ? null : parseStatus(status);
        batchPage = importBatchRepository.findByReportTypeAndStatusAndCompleteSnapshotOrderByCreatedAtDesc(
                resolvedSectionId.name(), importStatus, completeOnly, pageable);

        Page<ImportBatchDto> dtoPage = batchPage.map(ImportBatchDto::from);
        return ResponseEntity.ok(ApiResponse.ok(PageResponse.from(dtoPage), correlationId));
    }

    // -------------------------------------------------------------------------
    // GET /api/reports/{reportType}/imports/active
    // Returns the current active committed batch for a section, or null.
    // NOTE: This path MUST be declared before /{batchId} to avoid ambiguity.
    // -------------------------------------------------------------------------

    @GetMapping("/active")
    public ResponseEntity<ApiResponse<ImportBatchDto>> getActiveBatch(@PathVariable("reportType") String sectionId) {
        String correlationId = correlationId();

        ReportType resolvedSectionId = reportSectionRegistry.resolve(sectionId);

        Optional<ImportBatch> activeBatch = importBatchService.getActiveBatch(resolvedSectionId);

        ImportBatchDto dto = activeBatch.map(ImportBatchDto::from).orElse(null);
        return ResponseEntity.ok(ApiResponse.ok(dto, correlationId));
    }

    /** Current in-progress import for this report type. Returns null when the section is idle. */
    @GetMapping("/progress")
    public ResponseEntity<ApiResponse<ImportProgressDto>> getProgress(@PathVariable("reportType") String sectionId) {
        ReportType reportType = reportSectionRegistry.resolve(sectionId);
        ImportProgressDto progress = importBatchRepository.findInProgressBatch(reportType.name())
                .or(() -> importBatchRepository.findRecentlyFinishedBatch(reportType.name(), Instant.now().minusSeconds(60)))
                .map(this::progressDto).orElse(null);
        return ResponseEntity.ok(ApiResponse.ok(progress, correlationId()));
    }

    /** Progress for one batch, including completed history entries. */
    @GetMapping("/{batchId}/progress")
    public ResponseEntity<ApiResponse<ImportProgressDto>> getBatchProgress(
            @PathVariable("reportType") String sectionId, @PathVariable UUID batchId) {
        ReportType reportType = reportSectionRegistry.resolve(sectionId);
        if (!importBatchRepository.existsByIdAndReportType(batchId, reportType.name()))
            throw new ResourceNotFoundException("ImportBatch", batchId.toString());
        ImportBatch batch = importBatchService.getBatch(batchId);
        return ResponseEntity.ok(ApiResponse.ok(progressDto(batch), correlationId()));
    }

    private ImportProgressDto progressDto(ImportBatch batch) {
        String stage = batch.getStatus().name();
        boolean processing = switch (batch.getStatus()) {
            case RECEIVED, VALIDATING, STAGING, ENRICHING -> true;
            case RECONCILING -> batch.getErrorMessage() == null;
            default -> false;
        };
        long rowsProcessed = batch.getRowsDone();
        long rowsTotal = Math.max(batch.getTotalRows(), batch.getAcceptedRows());
        long resolvedFindings = 0;
        Integer stagePercent = null;
        String message;

        switch (batch.getStatus()) {
            case RECEIVED -> message = "Upload received; waiting for validation.";
            case VALIDATING -> message = "Validating report format and required columns.";
            case STAGING -> {
                rowsTotal = Math.max(batch.getTotalRows(), batch.getRowsDone());
                stagePercent = rowsTotal > 0 ? (int) Math.min(100, rowsProcessed * 100 / rowsTotal) : null;
                message = "Staging " + rowsProcessed + " of " + rowsTotal + " rows.";
            }
            case ENRICHING -> {
                EnrichmentRun run = enrichmentRunRepository.findFirstByImportBatchIdAndStatusOrderByStartedAtDesc(
                        batch.getId(), "RUNNING").orElse(null);
                rowsProcessed = run == null ? 0 : run.getProcessedRows();
                rowsTotal = batch.getAcceptedRows();
                stagePercent = rowsTotal > 0 ? (int) Math.min(100, rowsProcessed * 100 / rowsTotal) : null;
                message = rowsTotal > 0 ? rowsProcessed + " of " + rowsTotal + " rows enriched." : "Preparing enrichment.";
            }
            case RECONCILING -> {
                FindingReconciliationRun run = findingReconciliationRunRepository
                        .findFirstByImportBatchIdOrderByStartedAtDesc(batch.getId()).orElse(null);
                if (run != null) {
                    rowsProcessed = run.getProcessedRows();
                    rowsTotal = batch.getAcceptedRows();
                    resolvedFindings = run.getMissingSnapshot();
                    stagePercent = rowsTotal > 0 ? (int) Math.min(100, rowsProcessed * 100 / rowsTotal) : null;
                }
                message = !processing ? "Reconciliation is paused. Resume it from Import history."
                        : "Reconciling " + rowsProcessed + " of " + rowsTotal + " source rows.";
            }
            case COMMITTED -> message = "Report import completed successfully.";
            case FAILED -> message = "Report import failed. Review Import history for details.";
            case CANCELLED -> message = "Report import was cancelled.";
            case STAGED_PARTIAL -> message = "Partial report staged; waiting for a complete report.";
            case MERGED -> message = "Partial report merged into its complete report.";
            default -> message = "Import processing is underway.";
        }

        if (!processing && batch.getErrorMessage() != null) message = batch.getErrorMessage();
        return ImportProgressDto.from(batch, stage, processing, message, rowsProcessed, rowsTotal,
                resolvedFindings, stagePercent);
    }

    // -------------------------------------------------------------------------
    // GET /api/reports/{reportType}/imports/{batchId}
    // Full batch detail including stage breakdown.
    // Verifies that batchId belongs to sectionId (IDOR protection).
    // -------------------------------------------------------------------------

    @GetMapping("/{batchId}")
    public ResponseEntity<ApiResponse<ImportBatchDetailDto>> getBatchDetail(
            @PathVariable("reportType") String sectionId,
            @PathVariable UUID batchId) {

        String correlationId = correlationId();

        // Validate section
        ReportType resolvedSectionId = reportSectionRegistry.resolve(sectionId);

        // IDOR check: batch must belong to this section
        boolean belongs = importBatchRepository.existsByIdAndReportType(
                batchId, resolvedSectionId.name());
        if (!belongs) {
            throw new ResourceNotFoundException("ImportBatch", batchId.toString());
        }

        ImportBatch batch = importBatchService.getBatch(batchId);
        List<ImportBatchStage> stages = importBatchService.getBatchStages(batchId);

        return ResponseEntity.ok(ApiResponse.ok(ImportBatchDetailDto.from(batch, stages), correlationId));
    }

    @PostMapping("/{batchId}/reconciliation/retry")
    public ResponseEntity<ApiResponse<ImportBatchDto>> retryReconciliation(@PathVariable("reportType") String sectionId,
            @PathVariable UUID batchId) {
        ImportBatch batch = importBatchService.getBatch(batchId);
        if (!sectionId.equals(batch.getReportSection().getId()))
            throw new ResourceNotFoundException("ImportBatch", batchId.toString());
        ImportBatch retried = reportIngestionService.resumeReconciliation(batchId);
        return ResponseEntity.ok(ApiResponse.ok(ImportBatchDto.from(retried), correlationId()));
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private ImportStatus parseStatus(String status) {
        try {
            return ImportStatus.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ValidationException("Unknown import status filter: " + status);
        }
    }

    private String correlationId() {
        String id = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return id != null ? id : "unknown";
    }

    private String diagnosticCode(ImportBatchDto batch) {
        String details = importBatchRepository.findById(batch.id()).map(ImportBatch::getErrorDetails).orElse(null);
        if (details != null) {
            for (String field : details.split(";")) {
                if (field.startsWith("code=")) {
                    String code = field.substring("code=".length());
                    if (code.matches("[A-Z0-9_]{1,80}")) return code;
                }
            }
        }
        return "IMPORT_PROCESSING_FAILED";
    }
}

