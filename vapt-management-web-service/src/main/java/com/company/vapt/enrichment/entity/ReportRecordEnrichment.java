package com.company.vapt.enrichment.entity;

import com.company.vapt.ingestion.entity.ReportImportRecord;

import java.time.Instant;
import java.util.UUID;

public class ReportRecordEnrichment {
    private UUID id;
    private EnrichmentRun enrichmentRun;
    private ReportImportRecord sourceRecord;
    private int sourceRowNumber;
    private int targetOrdinal;
    private String originalTarget;
    private String targetType;
    private String targetMatchStatus;
    private String matchReason;
    private String matchMethod;
    private String applicationDisplay;
    private String applicationNameStatus;
    private String ownerResolutionStatus;
    private String applicationResolutionStatus;
    private String enrichedValuesJson;
    private String candidateDetailsJson;
    private Instant createdAt;

    protected ReportRecordEnrichment() { }

    public ReportRecordEnrichment(EnrichmentRun run, ReportImportRecord source, int targetOrdinal,
                                  String originalTarget, String targetType, String targetMatchStatus,
                                  String matchReason, String matchMethod, String applicationDisplay,
                                  String applicationNameStatus, String ownerResolutionStatus,
                                  String applicationResolutionStatus, String enrichedValuesJson,
                                  String candidateDetailsJson) {
        this.id = UUID.randomUUID();
        this.enrichmentRun = run;
        this.sourceRecord = source;
        this.sourceRowNumber = source.getSourceRowNumber();
        this.targetOrdinal = targetOrdinal;
        this.originalTarget = originalTarget;
        this.targetType = targetType;
        this.targetMatchStatus = targetMatchStatus;
        this.matchReason = matchReason;
        this.matchMethod = matchMethod;
        this.applicationDisplay = applicationDisplay;
        this.applicationNameStatus = applicationNameStatus;
        this.ownerResolutionStatus = ownerResolutionStatus;
        this.applicationResolutionStatus = applicationResolutionStatus;
        this.enrichedValuesJson = enrichedValuesJson;
        this.candidateDetailsJson = candidateDetailsJson;
        this.createdAt = Instant.now();
    }

    public static ReportRecordEnrichment restore(UUID id, EnrichmentRun run, ReportImportRecord source,
            int sourceRowNumber, int targetOrdinal, String originalTarget, String targetType,
            String targetMatchStatus, String matchReason, String matchMethod, String applicationDisplay,
            String applicationNameStatus, String ownerResolutionStatus, String applicationResolutionStatus,
            String enrichedValuesJson, String candidateDetailsJson, Instant createdAt) {
        ReportRecordEnrichment result = new ReportRecordEnrichment(run, source, targetOrdinal, originalTarget,
                targetType, targetMatchStatus, matchReason, matchMethod, applicationDisplay, applicationNameStatus,
                ownerResolutionStatus, applicationResolutionStatus, enrichedValuesJson, candidateDetailsJson);
        result.id = id; result.sourceRowNumber = sourceRowNumber; result.createdAt = createdAt;
        return result;
    }

    public UUID getId() { return id; }
    public void setEnrichmentRun(EnrichmentRun enrichmentRun) { this.enrichmentRun = enrichmentRun; }
    public void setSourceRecord(ReportImportRecord sourceRecord) { this.sourceRecord = sourceRecord; }
    public EnrichmentRun getEnrichmentRun() { return enrichmentRun; }
    public ReportImportRecord getSourceRecord() { return sourceRecord; }
    public int getSourceRowNumber() { return sourceRowNumber; }
    public int getTargetOrdinal() { return targetOrdinal; }
    public String getOriginalTarget() { return originalTarget; }
    public String getTargetType() { return targetType; }
    public String getTargetMatchStatus() { return targetMatchStatus; }
    public String getMatchReason() { return matchReason; }
    public String getMatchMethod() { return matchMethod; }
    public String getApplicationDisplay() { return applicationDisplay; }
    public String getApplicationNameStatus() { return applicationNameStatus; }
    public String getOwnerResolutionStatus() { return ownerResolutionStatus; }
    public String getApplicationResolutionStatus() { return applicationResolutionStatus; }
    public String getEnrichedValuesJson() { return enrichedValuesJson; }
    public String getCandidateDetailsJson() { return candidateDetailsJson; }
    public Instant getCreatedAt() { return createdAt; }
}

