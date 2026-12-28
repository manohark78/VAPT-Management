package com.company.vapt.finding.service;

import com.company.vapt.finding.entity.Finding;

import com.company.vapt.common.observability.PerformanceTimer;
import com.company.vapt.finding.entity.FindingReconciliationRun;
import com.company.vapt.finding.repository.FindingReconciliationRunRepository;
import com.company.vapt.ingestion.service.ImportBatchService;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.service.ImportProcessingException;
import com.company.vapt.ingestion.repository.ReportImportRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import com.company.vapt.common.logging.SanitizedLogException;
import org.springframework.stereotype.Service;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class FindingReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(FindingReconciliationService.class);
    private final FindingReconciliationCoordinator coordinator;
    private final FindingReconciliationWorker worker;
    private final FindingReconciliationRunRepository runs;
    private final PerformanceTimer performanceTimer;
    private final ImportBatchService batches;
    private final ReportImportRecordRepository reportRecords;
    private final UniversalDashboardCache dashboardCache;
    private final ConcurrentMap<String, ReentrantLock> reportLocks = new ConcurrentHashMap<>();
    public FindingReconciliationService(FindingReconciliationCoordinator coordinator,
            FindingReconciliationWorker worker, FindingReconciliationRunRepository runs,
            PerformanceTimer performanceTimer, ImportBatchService batches,
            ReportImportRecordRepository reportRecords, UniversalDashboardCache dashboardCache) {
        this.coordinator = coordinator; this.worker = worker;
        this.runs = runs; this.performanceTimer = performanceTimer;
        this.batches = batches; this.reportRecords = reportRecords; this.dashboardCache = dashboardCache;
    }
    public PublishedReconciliation reconcileAndActivate(
            UUID batchId, String sectionId, String actor) {
        ReentrantLock lock = reportLocks.computeIfAbsent(sectionId, ignored -> new ReentrantLock(true));
        lock.lock();
        try {
            FindingReconciliationRun run = coordinator.start(batchId, sectionId, actor);
            FindingReconciliationWorker.ReconciliationResult result = processUntilComplete(run.getId());
            ImportBatch committed = batches.commitAndActivate(batchId);
            dashboardCache.invalidate(sectionId);
            return new PublishedReconciliation(result, committed);
        } finally {
            lock.unlock();
        }
    }

    /** Resumes the persisted cursor of an import whose reconciliation chunk failed. */
    public PublishedReconciliation resumeAndActivate(UUID batchId) {
        var cursor = runs.findFirstByImportBatchIdOrderByStartedAtDesc(batchId);
        if (cursor.isEmpty()) {
            ImportBatch pending = batches.getBatch(batchId);
            return reconcileAndActivate(batchId,pending.getReportSection().getId(),pending.getSourceFile().getUploadedBy());
        }
        FindingReconciliationRun run = cursor.get();
        String sectionId = run.getReportSection().getId();
        ReentrantLock lock = reportLocks.computeIfAbsent(sectionId, ignored -> new ReentrantLock(true));
        lock.lock();
        try {
            if ("COMPLETED".equals(run.getStatus())) {
                ImportBatch committed = batches.commitAndActivate(batchId);
                dashboardCache.invalidate(sectionId);
                return new PublishedReconciliation(result(run, true), committed);
            }
            if (!"RUNNING".equals(run.getStatus()))
                throw new IllegalStateException("Only a reconciliation with a durable RUNNING checkpoint can be resumed");
            FindingReconciliationWorker.ReconciliationResult result = processUntilComplete(run.getId());
            ImportBatch committed = batches.commitAndActivate(batchId);
            dashboardCache.invalidate(sectionId);
            return new PublishedReconciliation(result, committed);
        } finally {
            lock.unlock();
        }
    }

    public record PublishedReconciliation(FindingReconciliationWorker.ReconciliationResult result, ImportBatch batch) { }

    private FindingReconciliationWorker.ReconciliationResult processUntilComplete(UUID runId) {
        FindingReconciliationRun run = runs.findById(runId).orElseThrow();
        Set<String> duplicateIdentities = reportRecords.findDuplicateIdentities(run.getImportBatch().getId());
        String previousRun = MDC.get("runId");
        String previousBatch = MDC.get("batchId");
        String previousReport = MDC.get("reportType");
        java.time.Instant startedAt = java.time.Instant.now();
        long startedNanos = System.nanoTime();
        MDC.put("runId", runId.toString());
        MDC.put("batchId", run.getImportBatch().getId().toString());
        MDC.put("reportType", run.getReportSection().getId());
        try {
            log.info("operation=finding.reconciliation event=started status=RUNNING runId={} batchId={} reportType={} scope=report-section checkpointPhase={} lastSourceRow={} startedAt={}",
                    runId, run.getImportBatch().getId(), run.getReportSection().getId(),
                    run.getReconciliationPhase(), run.getLastSourceRowNumber(), startedAt);
            FindingReconciliationWorker.ReconciliationResult result;
            do {
                result = worker.process(runId, duplicateIdentities);
            } while (!result.complete());
            log.info("operation=finding.reconciliation event=completed status=SUCCESS runId={} batchId={} reportType={} recordsScanned={} baseline={} added={} carried={} reopened={} unmatched={} missing={} startedAt={} completedAt={} durationMs={}",
                    runId, run.getImportBatch().getId(), run.getReportSection().getId(), result.processedRows(),
                    result.baselineFindings(), result.newFindings(), result.existingOpen(), result.reopened(),
                    result.unmatchedIdentity(), result.missingFromCompleteSnapshot(), startedAt, java.time.Instant.now(),
                    Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L));
            return result;
        } catch (Exception failure) {
            log.error("operation=finding.reconciliation event=paused status=RETRYABLE runId={} batchId={} reportType={} checkpointPhase={} lastSourceRow={} startedAt={} completedAt={} durationMs={}",
                    runId, run.getImportBatch().getId(), run.getReportSection().getId(),
                    run.getReconciliationPhase(), run.getLastSourceRowNumber(), startedAt, java.time.Instant.now(),
                    Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L), SanitizedLogException.from(failure));
            String code = "RECONCILIATION_FAILED";
            String safeMessage = "Finding reconciliation paused. The previous active report and staged rows are retained; an administrator can resume from the last committed chunk.";
            performanceTimer.recordDuration("finding.reconciliation", "RECONCILING", "FAILURE",
                    java.time.Duration.ZERO);
            throw new ImportProcessingException("RECONCILING", code, safeMessage);
        } finally {
            restore("runId", previousRun);
            restore("batchId", previousBatch);
            restore("reportType", previousReport);
        }
    }

    private void restore(String key, String value) {
        if (value == null) MDC.remove(key); else MDC.put(key, value);
    }

    private FindingReconciliationWorker.ReconciliationResult result(FindingReconciliationRun run, boolean complete) {
        return new FindingReconciliationWorker.ReconciliationResult(run.getProcessedRows(), run.getBaselineFindings(),
                run.getNewFindings(), run.getExistingOpen(), run.getUnmatchedIdentity(), run.getExistingClosed(),
                run.getReopenedFindings(), run.getReturnedUnresolved(), run.getMissingSnapshot(), complete);
    }
}

