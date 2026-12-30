package com.company.vapt.report.entity;

import com.company.vapt.report.domain.ReconciliationType;
import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.Subselect;
import java.time.Instant;

/**
 * JPA entity representing a canonical report section in the database.
 */
@Entity
@Immutable
@Subselect("select 'gcp_va' as id,'GCP VA' as display_name,'GCP Vulnerability Assessment' as description,'UID_BASED' as reconciliation_type,true as enabled,current_timestamp as created_at,current_timestamp as updated_at union all select 'internal_va','Internal VA Brinqa','Internal Vulnerability Assessment via Brinqa platform','UID_BASED',true,current_timestamp,current_timestamp union all select 'wiz_va','Wiz','Wiz Cloud Security Assessment','UID_BASED',true,current_timestamp,current_timestamp union all select 'verizon_network_pt','Verizon Network PT','Verizon Network Penetration Test','UID_BASED',true,current_timestamp,current_timestamp union all select 'verizon_gcp_pt','Verizon GCP PT','Verizon GCP Cloud Penetration Test','UID_BASED',true,current_timestamp,current_timestamp union all select 'appsec_findings_pt','AppSec Findings PT','Application Security Penetration Testing Findings','FINDING_ID_BASED',true,current_timestamp,current_timestamp")
public class ReportSection {

    @Id
    @Column(name = "id", length = 50, nullable = false)
    private String id;

    @Column(name = "display_name", length = 100, nullable = false)
    private String displayName;

    @Column(name = "description", length = 500)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "reconciliation_type", length = 50, nullable = false)
    private ReconciliationType reconciliationType;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ReportSection() {
        // Required by JPA
    }

    public ReportSection(String id, String displayName, String description, ReconciliationType reconciliationType, boolean enabled) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
        this.reconciliationType = reconciliationType;
        this.enabled = enabled;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public ReconciliationType getReconciliationType() {
        return reconciliationType;
    }

    public void setReconciliationType(ReconciliationType reconciliationType) {
        this.reconciliationType = reconciliationType;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}

