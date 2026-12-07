package com.company.vapt.enrichment.entity;

import com.company.vapt.ingestion.entity.ImportBatch;

import java.time.Instant;
import java.util.UUID;

public class EnrichmentRun {
    private UUID id;
    private ImportBatch importBatch;
    private String reportSectionId;
    private UUID serverVersionId;
    private UUID networkVersionId;
    private UUID gcpVersionId;
    private UUID ownerEmailMappingVersionId;
    private UUID applicationInventoryVersionId;
    private String status;
    private String mappingMethod;
    private String actorUserId;
    private String correlationId;
    private Instant startedAt;
    private Instant completedAt;
    private long processedRows;
    private long matchedRows;
    private long unmatchedRows;
    private long ambiguousRows;
    private String diagnosticCode;
    private String diagnosticMessage;

    protected EnrichmentRun() { }

    public EnrichmentRun(UUID id, ImportBatch batch, UUID serverVersionId, UUID ownerEmailMappingVersionId,
                         UUID applicationInventoryVersionId, String actorUserId, String correlationId) {
        this(id, batch, serverVersionId, null, null, ownerEmailMappingVersionId, applicationInventoryVersionId, actorUserId, correlationId);
    }

    public EnrichmentRun(UUID id, ImportBatch batch, UUID serverVersionId, UUID networkVersionId, UUID gcpVersionId,
                         UUID ownerEmailMappingVersionId, UUID applicationInventoryVersionId, String actorUserId, String correlationId) {
        this.id = id;
        this.importBatch = batch;
        this.reportSectionId = batch.getReportSection().getId();
        this.serverVersionId = serverVersionId;
        this.networkVersionId = networkVersionId;
        this.gcpVersionId = gcpVersionId;
        this.ownerEmailMappingVersionId = ownerEmailMappingVersionId;
        this.applicationInventoryVersionId = applicationInventoryVersionId;
        this.actorUserId = actorUserId;
        this.correlationId = correlationId;
        this.mappingMethod = "REPORT_TO_CMDB_V1";
        this.status = "RUNNING";
        this.startedAt = Instant.now();
    }

    public static EnrichmentRun restore(UUID id, ImportBatch batch, UUID server, UUID network, UUID gcp,
            UUID ownerMapping, UUID applications, String status, String mappingMethod, String actor,
            String correlationId, Instant startedAt, Instant completedAt, long processed, long matched,
            long unmatched, long ambiguous, String diagnosticCode, String diagnosticMessage) {
        EnrichmentRun run = new EnrichmentRun(id, batch, server, network, gcp, ownerMapping, applications, actor, correlationId);
        run.status = status; run.mappingMethod = mappingMethod; run.startedAt = startedAt; run.completedAt = completedAt;
        run.processedRows = processed; run.matchedRows = matched; run.unmatchedRows = unmatched;
        run.ambiguousRows = ambiguous; run.diagnosticCode = diagnosticCode; run.diagnosticMessage = diagnosticMessage;
        return run;
    }

    public void addCounts(long processed, long matched, long unmatched, long ambiguous) {
        this.processedRows += processed;
        this.matchedRows += matched;
        this.unmatchedRows += unmatched;
        this.ambiguousRows += ambiguous;
    }

    public void complete() { this.status = "COMPLETED"; this.completedAt = Instant.now(); }
    public void fail(String code, String message) {
        this.status = "FAILED";
        this.completedAt = Instant.now();
        this.diagnosticCode = code;
        this.diagnosticMessage = message;
    }

    public UUID getId() { return id; }
    public ImportBatch getImportBatch() { return importBatch; }
    public String getReportType() { return reportSectionId; }
    public UUID getServerVersionId() { return serverVersionId; }
    public UUID getNetworkVersionId() { return networkVersionId; }
    public UUID getGcpVersionId() { return gcpVersionId; }
    public UUID getOwnerEmailMappingVersionId() { return ownerEmailMappingVersionId; }
    public UUID getApplicationInventoryVersionId() { return applicationInventoryVersionId; }
    public String getStatus() { return status; }
    public String getMappingMethod() { return mappingMethod; }
    public String getActorUserId() { return actorUserId; }
    public String getCorrelationId() { return correlationId; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public long getProcessedRows() { return processedRows; }
    public long getMatchedRows() { return matchedRows; }
    public long getUnmatchedRows() { return unmatchedRows; }
    public long getAmbiguousRows() { return ambiguousRows; }
    public String getDiagnosticCode() { return diagnosticCode; }
    public String getDiagnosticMessage() { return diagnosticMessage; }
}

