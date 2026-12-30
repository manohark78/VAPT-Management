package com.company.vapt.finding.entity;

import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;

public class FindingCommentRevision {
    private UUID id;
    @Transient private FindingComment comment;
    private int revisionNumber;
    private String eventType;
    private String text;
    private String actorUserId;
    private Instant createdAt;
    protected FindingCommentRevision() { }
    public static FindingCommentRevision restore(UUID id, FindingComment comment, int revisionNumber, String eventType, String text, String actorUserId, Instant createdAt) {
        return new FindingCommentRevision(id, comment, revisionNumber, eventType, text, actorUserId, createdAt);
    }
    public FindingCommentRevision(UUID id, FindingComment comment, int revisionNumber, String eventType, String text, String actorUserId, Instant createdAt) {
        this.id=id; this.comment=comment; this.revisionNumber=revisionNumber; this.eventType=eventType; this.text=text; this.actorUserId=actorUserId; this.createdAt=createdAt;
    }
    public UUID getId(){return id;} public FindingComment getComment(){return comment;}
    public int getRevisionNumber(){return revisionNumber;} public String getEventType(){return eventType;}
    public String getText(){return text;} public String getActorUserId(){return actorUserId;} public Instant getCreatedAt(){return createdAt;}
}

