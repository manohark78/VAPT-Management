package com.company.vapt.finding.entity;

import com.company.vapt.report.entity.ReportSection;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.Subselect;
import org.hibernate.annotations.Synchronize;

import java.time.Instant;
import java.util.UUID;

/** Read-only polymorphic view of the six current-state finding tables. Writes use ReportFindingRepository. */
@Entity
@BatchSize(size = 100)
@Immutable
@Subselect("""
        select id,'internal_va' as report_section_id,coalesce(uid,record_id) as source_uid,lifecycle_state,created_at,updated_at,closed_at,closed_by_user_id,closed_reason,ip_address,application_name,app_tag,owner_email from internal_va_finding
        union all select id,'gcp_va',coalesce(uid,record_id),lifecycle_state,created_at,updated_at,closed_at,closed_by_user_id,closed_reason,ip_address,application_name,app_tag,owner_email from gcp_va_finding
        union all select id,'wiz_va',coalesce(uid,record_id),lifecycle_state,created_at,updated_at,closed_at,closed_by_user_id,closed_reason,ip_address,application_name,app_tag,owner_email from wiz_va_finding
        union all select id,'verizon_network_pt',coalesce(uid,record_id),lifecycle_state,created_at,updated_at,closed_at,closed_by_user_id,closed_reason,ip_address,application_name,app_tag,owner_email from verizon_network_pt_finding
        union all select id,'verizon_gcp_pt',coalesce(uid,record_id),lifecycle_state,created_at,updated_at,closed_at,closed_by_user_id,closed_reason,ip_address,application_name,app_tag,owner_email from verizon_gcp_pt_finding
        union all select id,'appsec_findings_pt',coalesce(uid,record_id),lifecycle_state,created_at,updated_at,closed_at,closed_by_user_id,closed_reason,ip_address,application_name,app_tag,owner_email from appsec_findings_pt_finding
        """)
@Synchronize({"internal_va_finding","gcp_va_finding","wiz_va_finding","verizon_network_pt_finding","verizon_gcp_pt_finding","appsec_findings_pt_finding"})
public class Finding {
    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "report_section_id", nullable = false)
    private ReportSection reportSection;

    @Column(name = "source_uid", nullable = false, length = 1000)
    private String sourceUid;

    @Column(name = "lifecycle_state", nullable = false, length = 24)
    private String lifecycleState;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "closed_by_user_id")
    private String closedByUserId;

    @Column(name = "closed_reason", length = 500)
    private String closedReason;

    @Column(name = "ip_address") private String ipAddress;
    @Column(name = "application_name") private String applicationName;
    @Column(name = "app_tag") private String appTag;
    @Column(name = "owner_email") private String ownerEmail;

    protected Finding() { }

    public Finding(UUID id, ReportSection reportSection, String sourceUid, Instant now) {
        this.id = id;
        this.reportSection = reportSection;
        this.sourceUid = sourceUid;
        this.lifecycleState = "OPEN";
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public ReportSection getReportSection() { return reportSection; }
    public String getSourceUid() { return sourceUid; }
    public String getLifecycleState() { return lifecycleState; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getClosedAt() { return closedAt; }
    public String getClosedByUserId() { return closedByUserId; }
    public String getClosedReason() { return closedReason; }
    public String getIpAddress() { return ipAddress; }
    public String getApplicationName() { return applicationName; }
    public String getAppTag() { return appTag; }
    public String getOwnerEmail() { return ownerEmail; }
    public void restoreLifecycle(String state, Instant updated, Instant closedAt, String closedBy, String reason) {
        this.lifecycleState = state;
        this.updatedAt = updated;
        this.closedAt = closedAt;
        this.closedByUserId = closedBy;
        this.closedReason = reason;
    }
    public void restoreContext(String ip, String application, String tag) {
        this.ipAddress=ip; this.applicationName=application; this.appTag=tag;
    }
    public void close(String actor, String reason, Instant now) {
        this.lifecycleState = "CLOSED"; this.closedByUserId = actor; this.closedReason = reason;
        this.closedAt = now; this.updatedAt = now;
    }
    public void reopen(Instant now) {
        this.lifecycleState = "OPEN"; this.closedByUserId = null; this.closedReason = null;
        this.closedAt = null; this.updatedAt = now;
    }
}

