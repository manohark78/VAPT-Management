package com.company.vapt.finding.entity;

import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.report.entity.ReportSection;

import java.time.Instant;
import java.util.UUID;

/** Mutable reconciliation checkpoint stored under the owning report batch diagnostics. */
public class FindingReconciliationRun {
    private UUID id;

    private ImportBatch importBatch;

    private ReportSection reportSection;

    private String status;

    private String actorUserId;

    private String correlationId;

    private Instant startedAt;

    private Instant completedAt;

    private long processedRows;

    private long newFindings;

    private long baselineFindings;

    private long existingOpen;

    private long unmatchedIdentity;

    private long existingClosed;
    private long reopenedFindings;
    private long returnedUnresolved;
    private long missingSnapshot;
    private int lastSourceRowNumber;
    private String reconciliationPhase = "SOURCE";
    private UUID lastMissingFindingId;

    private String diagnosticCode;

    private String diagnosticMessage;

    protected FindingReconciliationRun() { }

    public FindingReconciliationRun(UUID id, ImportBatch batch, ReportSection section,
                                   String actorUserId, String correlationId, Instant startedAt) {
        this.id = id;
        this.importBatch = batch;
        this.reportSection = section;
        this.actorUserId = actorUserId;
        this.correlationId = correlationId;
        this.startedAt = startedAt;
        this.status = "RUNNING";
    }

    public void restoreState(String status, Instant completedAt, long processedRows, long baselineFindings,
            long newFindings, long existingOpen, long unmatchedIdentity, long existingClosed,
            long reopenedFindings, long returnedUnresolved, long missingSnapshot, int lastSourceRowNumber,
            String reconciliationPhase, UUID lastMissingFindingId, String diagnosticCode, String diagnosticMessage) {
        this.status=status; this.completedAt=completedAt; this.processedRows=processedRows;
        this.baselineFindings=baselineFindings; this.newFindings=newFindings; this.existingOpen=existingOpen;
        this.unmatchedIdentity=unmatchedIdentity; this.existingClosed=existingClosed; this.reopenedFindings=reopenedFindings;
        this.returnedUnresolved=returnedUnresolved; this.missingSnapshot=missingSnapshot;
        this.lastSourceRowNumber=lastSourceRowNumber; this.reconciliationPhase=reconciliationPhase;
        this.lastMissingFindingId=lastMissingFindingId; this.diagnosticCode=diagnosticCode; this.diagnosticMessage=diagnosticMessage;
    }

    public void complete(long processed, long newRows, long existingRows, long unmatchedRows, Instant completed) {
        complete(processed, newRows, existingRows, unmatchedRows, 0, 0, 0, 0, completed);
    }

    public void complete(long processed, long newRows, long existingRows, long unmatchedRows,
                         long closedRows, long reopenedRows, long returnedRows, long missingRows, Instant completed) {
        complete(processed, 0, newRows, existingRows, unmatchedRows, closedRows, reopenedRows,
                returnedRows, missingRows, completed);
    }

    public void complete(long processed, long baselineRows, long newRows, long existingRows, long unmatchedRows,
                         long closedRows, long reopenedRows, long returnedRows, long missingRows, Instant completed) {
        this.status = "COMPLETED";
        this.processedRows = processed;
        this.baselineFindings = baselineRows;
        this.newFindings = newRows;
        this.existingOpen = existingRows;
        this.unmatchedIdentity = unmatchedRows;
        this.existingClosed = closedRows; this.reopenedFindings = reopenedRows;
        this.returnedUnresolved = returnedRows; this.missingSnapshot = missingRows;
        this.completedAt = completed;
        this.diagnosticCode = null;
        this.diagnosticMessage = null;
    }

    public void fail(String code, String message, Instant completed) {
        this.status = "FAILED";
        this.completedAt = completed;
        this.diagnosticCode = code;
        this.diagnosticMessage = message;
    }

    public void recordChunk(int lastSourceRow, String phase, long processed, long baseline, long newRows,
            long existingRows, long unmatchedRows, long closedRows, long reopenedRows, long returnedRows,
            long missingRows) {
        this.lastSourceRowNumber = Math.max(this.lastSourceRowNumber, lastSourceRow);
        this.reconciliationPhase = phase;
        this.processedRows += processed;
        this.baselineFindings += baseline;
        this.newFindings += newRows;
        this.existingOpen += existingRows;
        this.unmatchedIdentity += unmatchedRows;
        this.existingClosed += closedRows;
        this.reopenedFindings += reopenedRows;
        this.returnedUnresolved += returnedRows;
        this.missingSnapshot += missingRows;
    }

    public void completeFromProgress(Instant completed) {
        this.status = "COMPLETED";
        this.reconciliationPhase = "COMPLETE";
        this.completedAt = completed;
        this.diagnosticCode = null;
        this.diagnosticMessage = null;
    }

    public void advanceMissingCursor(UUID findingId) { this.lastMissingFindingId = findingId; }

    public UUID getId() { return id; }
    public ImportBatch getImportBatch() { return importBatch; }
    public ReportSection getReportSection() { return reportSection; }
    public String getStatus() { return status; }
    public String getActorUserId() { return actorUserId; }
    public String getCorrelationId() { return correlationId; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public long getProcessedRows() { return processedRows; }
    public long getNewFindings() { return newFindings; }
    public long getBaselineFindings() { return baselineFindings; }
    public long getExistingOpen() { return existingOpen; }
    public long getUnmatchedIdentity() { return unmatchedIdentity; }
    public long getExistingClosed() { return existingClosed; }
    public long getReopenedFindings() { return reopenedFindings; }
    public long getReturnedUnresolved() { return returnedUnresolved; }
    public long getMissingSnapshot() { return missingSnapshot; }
    public int getLastSourceRowNumber() { return lastSourceRowNumber; }
    public String getReconciliationPhase() { return reconciliationPhase; }
    public UUID getLastMissingFindingId() { return lastMissingFindingId; }
    public String getDiagnosticCode() { return diagnosticCode; }
    public String getDiagnosticMessage() { return diagnosticMessage; }
}

