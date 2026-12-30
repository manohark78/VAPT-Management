package com.company.vapt.ingestion.entity;

import java.time.Instant;
import java.util.UUID;

/** In-memory view of a row in the report-specific transient stage table. */
public class ReportImportRecord {

    private UUID id;

    private ImportBatch importBatch;

    private int sourceRowNumber;

    private String sourceIdentity;

    private String sourceValues;

    private Instant createdAt;

    protected ReportImportRecord() { }

    public ReportImportRecord(ImportBatch batch, int sourceRowNumber, String sourceIdentity, String sourceValues) {
        this.id = sourceId(batch.getId(), sourceRowNumber);
        this.importBatch = batch;
        this.sourceRowNumber = sourceRowNumber;
        this.sourceIdentity = sourceIdentity;
        this.sourceValues = sourceValues;
        this.createdAt = Instant.now();
    }

    public static ReportImportRecord restore(UUID id, ImportBatch batch, int sourceRowNumber) {
        ReportImportRecord row = new ReportImportRecord(batch, sourceRowNumber, null, "{}");
        row.id = id;
        return row;
    }

    public static ReportImportRecord restore(UUID id, ImportBatch batch, int sourceRowNumber,
            String sourceIdentity, String sourceValues) {
        ReportImportRecord row = new ReportImportRecord(batch, sourceRowNumber, sourceIdentity, sourceValues);
        row.id = id;
        return row;
    }

    public static UUID sourceId(UUID batchId,int rowNumber) {
        return UUID.nameUUIDFromBytes((batchId+":"+rowNumber).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public UUID getId() { return id; }
    public ImportBatch getImportBatch() { return importBatch; }
    public int getSourceRowNumber() { return sourceRowNumber; }
    public String getSourceIdentity() { return sourceIdentity; }
    public String getSourceValues() { return sourceValues; }
    public Instant getCreatedAt() { return createdAt; }
}

