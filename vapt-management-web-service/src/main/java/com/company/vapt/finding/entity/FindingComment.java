package com.company.vapt.finding.entity;

import com.company.vapt.report.entity.ReportSection;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;

public class FindingComment {
    @Id private UUID id;
    @Transient private ReportSection reportSection;
    @Transient private Finding finding;
    @Column(name = "ip_address", nullable = false) private String ipAddress;
    @Column(name = "application_name", nullable = false) private String applicationName;
    @Column(name = "app_tag", nullable = false) private String appTag;
    @Column(name = "comment_text", nullable = false) private String commentText;
    @Column(name = "actor_user_id", nullable = false) private String actorUserId;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at") private Instant updatedAt;
    @Column(name = "deleted", nullable = false) private boolean deleted = false;
    @Column(name = "version", nullable = false) private long version;
    @Column(name = "idempotency_key") private UUID idempotencyKey;
    protected FindingComment() { }
    public FindingComment(UUID id, ReportSection section, Finding finding, String ip, String application,
                          String appTag, String text, String actor, Instant createdAt) {
        this(id, section, finding, ip, application, appTag, text, actor, createdAt, null);
    }
    public FindingComment(UUID id, ReportSection section, Finding finding, String ip, String application,
                          String appTag, String text, String actor, Instant createdAt, UUID idempotencyKey) {
        this.id=id; this.reportSection=section; this.finding=finding; this.ipAddress=ip;
        this.applicationName=application; this.appTag=appTag; this.commentText=text;
        this.actorUserId=actor; this.createdAt=createdAt; this.idempotencyKey=idempotencyKey;
    }
    public UUID getId(){return id;} public ReportSection getReportSection(){return reportSection;}
    public Finding getFinding(){return finding;} public String getIpAddress(){return ipAddress;}
    public String getApplicationName(){return applicationName;} public String getAppTag(){return appTag;}
    public String getCommentText(){return commentText;} public String getActorUserId(){return actorUserId;}
    public Instant getCreatedAt(){return createdAt;}
    public Instant getUpdatedAt(){return updatedAt;}
    public boolean isDeleted(){return deleted;}
    public long getVersion(){return version;}
    public UUID getIdempotencyKey(){return idempotencyKey;}
    public void setVersion(long version){this.version=version;}
    public void updateText(String text, Instant at){this.commentText=text;this.updatedAt=at;}
    public void softDelete(Instant at){this.deleted=true;this.updatedAt=at;}
}

