package com.company.vapt.finding.entity;

import jakarta.persistence.*;
import org.hibernate.Length;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "finding_comment_revision", uniqueConstraints =
        @UniqueConstraint(name = "uk_finding_comment_revision_number", columnNames = {"comment_id", "revision_number"}))
public class FindingCommentRevision {
    @Id private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "comment_id", nullable = false) private FindingComment comment;
    @Column(name = "revision_number", nullable = false) private int revisionNumber;
    @Column(name = "event_type", nullable = false, length = 16) private String eventType;
    @Column(name = "revision_text", nullable = false, length = Length.LONG32) private String text;
    @Column(name = "actor_user_id", nullable = false) private String actorUserId;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected FindingCommentRevision() { }
    public FindingCommentRevision(UUID id, FindingComment comment, int revisionNumber, String eventType, String text, String actorUserId, Instant createdAt) {
        this.id=id; this.comment=comment; this.revisionNumber=revisionNumber; this.eventType=eventType; this.text=text; this.actorUserId=actorUserId; this.createdAt=createdAt;
    }
    public UUID getId(){return id;} public FindingComment getComment(){return comment;}
    public int getRevisionNumber(){return revisionNumber;} public String getEventType(){return eventType;}
    public String getText(){return text;} public String getActorUserId(){return actorUserId;} public Instant getCreatedAt(){return createdAt;}
}
