package com.company.vapt.ingestion.entity;

import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.report.entity.ReportSection;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * JPA entity representing an import batch lifecycle record.
 * Supports optimistic locking, explicit state tracking, and DB-level active snapshot uniqueness.
 */
public class ImportBatch {

    private UUID id;

    private ReportSection reportSection;

    private SourceFile sourceFile;

    private ImportStatus status;

    private Long versionNumber;

    private boolean active;

    private boolean completeSnapshot;

    private String activeSectionId;

    private int totalRows;
    private long rowsDone;

    private int acceptedRows;

    private int rejectedRows;

    private String errorMessage;

    private String errorDetails;
    private String diagnostics;

    private Instant createdAt;

    private Instant startedAt;

    private Instant completedAt;
    private LocalDate reportDate;

    protected ImportBatch() {
        // Required by JPA
    }

    public ImportBatch(UUID id, ReportSection reportSection, SourceFile sourceFile) {
        this.id = id != null ? id : UUID.randomUUID();
        this.reportSection = reportSection;
        this.sourceFile = sourceFile;
        this.status = ImportStatus.RECEIVED;
        this.active = false;
        this.completeSnapshot = true;
        this.activeSectionId = null;
        this.totalRows = 0;
        this.acceptedRows = 0;
        this.rejectedRows = 0;
        this.createdAt = Instant.now();
    }

    public static ImportBatch restore(UUID id, ReportSection reportSection, SourceFile sourceFile,
                                      ImportStatus status, Long versionNumber, boolean active,
                                      boolean completeSnapshot, int totalRows, long rowsDone, int acceptedRows, int rejectedRows,
                                      String errorMessage, String errorDetails, String diagnostics, Instant createdAt,
                                      Instant startedAt, Instant completedAt, LocalDate reportDate) {
        ImportBatch batch = new ImportBatch(id, reportSection, sourceFile);
        batch.status = status;
        batch.versionNumber = versionNumber;
        batch.active = active;
        batch.activeSectionId = active ? reportSection.getId() : null;
        batch.completeSnapshot = completeSnapshot;
        batch.totalRows = totalRows;
        batch.rowsDone = rowsDone;
        batch.acceptedRows = acceptedRows;
        batch.rejectedRows = rejectedRows;
        batch.errorMessage = errorMessage;
        batch.errorDetails = errorDetails;
        batch.diagnostics = diagnostics;
        batch.createdAt = createdAt;
        batch.startedAt = startedAt;
        batch.completedAt = completedAt;
        batch.reportDate = reportDate;
        return batch;
    }

    public void markCommittedAndActive() {
        this.status = ImportStatus.COMMITTED;
        this.active = true;
        this.activeSectionId = this.reportSection.getId();
        this.completedAt = Instant.now();
        this.errorMessage = null;
        this.errorDetails = null;
    }

    public void deactivate() {
        this.active = false;
        this.activeSectionId = null;
    }

    public void markFailed(String message, String details) {
        this.status = ImportStatus.FAILED;
        this.active = false;
        this.activeSectionId = null;
        this.errorMessage = message;
        this.errorDetails = details;
        this.completedAt = Instant.now();
    }

    public void markCancelled(String message) {
        this.status = ImportStatus.CANCELLED;
        this.active = false;
        this.activeSectionId = null;
        this.errorMessage = message;
        this.completedAt = Instant.now();
    }

    public void markMerged() {
        this.status = ImportStatus.MERGED;
        this.active = false;
        this.activeSectionId = null;
        this.completedAt = Instant.now();
        this.errorMessage = null;
        this.errorDetails = null;
    }

    public UUID getId() {
        return id;
    }

    public ReportSection getReportSection() {
        return reportSection;
    }

    public SourceFile getSourceFile() {
        return sourceFile;
    }

    public ImportStatus getStatus() {
        return status;
    }

    public void setStatus(ImportStatus status) {
        this.status = status;
    }

    public Long getVersionNumber() {
        return versionNumber;
    }
    public void setVersionNumber(Long versionNumber) { this.versionNumber = versionNumber; }

    public boolean isActive() {
        return active;
    }

    public boolean isCompleteSnapshot() { return completeSnapshot; }
    public void setCompleteSnapshot(boolean completeSnapshot) { this.completeSnapshot = completeSnapshot; }

    public String getActiveSectionId() {
        return activeSectionId;
    }

    public int getTotalRows() {
        return totalRows;
    }
    public long getRowsDone() { return rowsDone; }
    public void setRowsDone(long rowsDone) { this.rowsDone = rowsDone; }

    public void setTotalRows(int totalRows) {
        this.totalRows = totalRows;
    }

    public int getAcceptedRows() {
        return acceptedRows;
    }

    public void setAcceptedRows(int acceptedRows) {
        this.acceptedRows = acceptedRows;
    }

    public int getRejectedRows() {
        return rejectedRows;
    }

    public void setRejectedRows(int rejectedRows) {
        this.rejectedRows = rejectedRows;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getErrorDetails() {
        return errorDetails;
    }
    public String getDiagnostics() { return diagnostics; }
    public void setDiagnostics(String diagnostics) { this.diagnostics = diagnostics; }

    public void setErrorDetails(String errorDetails) {
        this.errorDetails = errorDetails;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }
    public LocalDate getReportDate() { return reportDate; }
    public void setReportDate(LocalDate reportDate) { this.reportDate = reportDate; }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }
}

