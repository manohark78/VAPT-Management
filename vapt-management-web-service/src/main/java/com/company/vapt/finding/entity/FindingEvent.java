package com.company.vapt.finding.entity;

import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.ReportImportRecord;

import java.time.Instant;
import java.util.UUID;

/** Append-only record of the lifecycle classifications supported in Phase 6A. */
public class FindingEvent {
    private UUID id;

    private Finding finding;

    private ImportBatch importBatch;

    private ReportImportRecord sourceRecord;

    private String eventType;

    private Instant occurredAt;

    private String actorUserId;

    private String details;

    protected FindingEvent() { }

    public FindingEvent(UUID id, Finding finding, ImportBatch batch, ReportImportRecord sourceRecord,
                        String eventType, Instant occurredAt) {
        this(id, finding, batch, sourceRecord, eventType, occurredAt, null, null);
    }

    public FindingEvent(UUID id, Finding finding, ImportBatch batch, ReportImportRecord sourceRecord,
                        String eventType, Instant occurredAt, String actorUserId, String details) {
        this.id = id;
        this.finding = finding;
        this.importBatch = batch;
        this.sourceRecord = sourceRecord;
        this.eventType = eventType;
        this.occurredAt = occurredAt;
        this.actorUserId = actorUserId;
        this.details = details;
    }

    public static FindingEvent restore(UUID id, Finding finding, ImportBatch batch, String eventType,
            Instant occurredAt, String actorUserId, String details) {
        return new FindingEvent(id,finding,batch,null,eventType,occurredAt,actorUserId,details);
    }

    public UUID getId() { return id; }
    public Finding getFinding() { return finding; }
    public ImportBatch getImportBatch() { return importBatch; }
    public ReportImportRecord getSourceRecord() { return sourceRecord; }
    public String getEventType() { return eventType; }
    public Instant getOccurredAt() { return occurredAt; }
    public String getActorUserId() { return actorUserId; }
    public String getDetails() { return details; }
}

