package com.company.vapt.ingestion.entity;

import com.company.vapt.ingestion.domain.StageStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity representing a structured, queryable operational record of an individual stage duration.
 */
public class ImportBatchStage {

    private Long id;

    private ImportBatch batch;
    private UUID batchId;

    private String stage;

    private StageStatus status;

    private long durationMs;

    private Instant startedAt;

    private Instant completedAt;

    private String details;

    protected ImportBatchStage() {
        // Required by JPA
    }

    public ImportBatchStage(ImportBatch batch, String stage, StageStatus status, long durationMs, Instant startedAt, Instant completedAt, String details) {
        this.batch = batch;
        this.batchId = batch.getId();
        this.stage = stage;
        this.status = status;
        this.durationMs = durationMs;
        this.startedAt = startedAt;
        this.completedAt = completedAt;
        this.details = details;
    }

    public ImportBatchStage(Long id, UUID batchId, String stage, StageStatus status, long durationMs,
                            Instant startedAt, Instant completedAt, String details) {
        this.id = id; this.batchId = batchId; this.stage = stage; this.status = status;
        this.durationMs = durationMs; this.startedAt = startedAt; this.completedAt = completedAt; this.details = details;
    }

    public Long getId() {
        return id;
    }

    public ImportBatch getBatch() {
        return batch;
    }
    public UUID getBatchId() { return batchId; }

    public String getStage() {
        return stage;
    }

    public StageStatus getStatus() {
        return status;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public String getDetails() {
        return details;
    }
}

