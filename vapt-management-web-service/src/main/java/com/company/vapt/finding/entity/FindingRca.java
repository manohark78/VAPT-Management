package com.company.vapt.finding.entity;

import java.time.Instant;
import java.util.UUID;

/** Submission/review object persisted in the report-specific <r>_rca table. */
public class FindingRca {
    private UUID id;
    private Finding finding;
    private FindingEvent reopenEvent;
    private String narrative;
    private String status;
    private String submittedByUserId;
    private Instant submittedAt;
    private String reviewedByUserId;
    private Instant reviewedAt;
    private String reviewNote;
    protected FindingRca() { }
    public FindingRca(UUID id, Finding finding, FindingEvent event, String narrative, String actor, Instant at) {
        this.id=id; this.finding=finding; this.reopenEvent=event; this.narrative=narrative; this.status="PENDING"; this.submittedByUserId=actor; this.submittedAt=at;
    }
    public static FindingRca restore(UUID id, Finding finding, FindingEvent event, String narrative, String status,
            String submittedBy, Instant submittedAt, String reviewedBy, Instant reviewedAt, String note) {
        FindingRca result = new FindingRca(id,finding,event,narrative,submittedBy,submittedAt);
        result.status=status; result.reviewedByUserId=reviewedBy; result.reviewedAt=reviewedAt; result.reviewNote=note;
        return result;
    }
    public void review(String actor, boolean approve, String note, Instant at) { this.status=approve?"APPROVED":"REJECTED"; this.reviewedByUserId=actor; this.reviewedAt=at; this.reviewNote=note; }
    public UUID getId(){return id;} public Finding getFinding(){return finding;} public FindingEvent getReopenEvent(){return reopenEvent;}
    public String getNarrative(){return narrative;} public String getStatus(){return status;} public String getSubmittedByUserId(){return submittedByUserId;}
    public Instant getSubmittedAt(){return submittedAt;} public String getReviewedByUserId(){return reviewedByUserId;} public Instant getReviewedAt(){return reviewedAt;} public String getReviewNote(){return reviewNote;}
}

