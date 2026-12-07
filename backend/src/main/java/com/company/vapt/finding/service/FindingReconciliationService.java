package com.company.vapt.finding.service;

import com.company.vapt.finding.entity.Finding;

import com.company.vapt.common.observability.PerformanceTimer;
import com.company.vapt.finding.entity.FindingReconciliationRun;
import com.company.vapt.finding.repository.FindingReconciliationRunRepository;
import com.company.vapt.ingestion.service.ImportProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import com.company.vapt.common.logging.SanitizedLogException;
import org.springframework.stereotype.Service;
import java.util.UUID;

@Service
public class FindingReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(FindingReconciliationService.class);
    private final FindingReconciliationCoordinator coordinator;
    private final FindingReconciliationWorker worker;
    private final FindingReconciliationRunRepository runs;
    private final PerformanceTimer performanceTimer;
    public FindingReconciliationService(FindingReconciliationCoordinator coordinator,
            FindingReconciliationWorker worker, FindingReconciliationRunRepository runs,
            PerformanceTimer performanceTimer) {
        this.coordinator = coordinator; this.worker = worker;
        this.runs = runs; this.performanceTimer = performanceTimer;
    }
    public FindingReconciliationWorker.ReconciliationResult reconcileNewImport(
            UUID batchId, String sectionId, String actor) {
        FindingReconciliationRun run = coordinator.start(batchId, sectionId, actor);
        return processUntilComplete(run.getId());
    }

    /** Resumes the persisted cursor of an import whose reconciliation chunk failed. */
    public FindingReconciliationWorker.ReconciliationResult resumeImport(UUID batchId) {
        FindingReconciliationRun run = runs.findFirstByImportBatchIdOrderByStartedAtDesc(batchId)
                .orElseThrow(() -> new IllegalArgumentException("No reconciliation run exists for this import"));
        if ("COMPLETED".equals(run.getStatus())) return result(run, true);
        if (!"RUNNING".equals(run.getStatus()))
            throw new IllegalStateException("Only a reconciliation with a durable RUNNING checkpoint can be resumed");
        return processUntilComplete(run.getId());
    }

    private FindingReconciliationWorker.ReconciliationResult processUntilComplete(UUID runId) {
        FindingReconciliationRun run = runs.findById(runId).orElseThrow();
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
                result = worker.process(runId);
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

