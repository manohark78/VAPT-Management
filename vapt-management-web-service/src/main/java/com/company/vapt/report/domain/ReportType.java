package com.company.vapt.report.domain;

/**
 * Canonical identifiers for the six independent report sections in the VAPT platform.
 * 
 * Crucial Invariant: gcp_va and internal_va are completely distinct sources
 * with isolated import batches, finding namespaces, and dashboards.
 */
public enum ReportType {

    gcp_va(
            "gcp_va",
            "GCP VA",
            "GCP Vulnerability Assessment",
            ReconciliationType.UID_BASED,
            true
    ),
    internal_va(
            "internal_va",
            "Internal VA Brinqa",
            "Internal Vulnerability Assessment via Brinqa platform",
            ReconciliationType.UID_BASED,
            true
    ),
    wiz_va(
            "wiz_va",
            "Wiz",
            "Wiz Cloud Security Assessment",
            ReconciliationType.UID_BASED,
            true
    ),
    verizon_network_pt(
            "verizon_network_pt",
            "Verizon Network PT",
            "Verizon Network Penetration Test",
            ReconciliationType.UID_BASED,
            true
    ),
    verizon_gcp_pt(
            "verizon_gcp_pt",
            "Verizon GCP PT",
            "Verizon GCP Cloud Penetration Test",
            ReconciliationType.UID_BASED,
            true
    ),
    appsec_findings_pt(
            "appsec_findings_pt",
            "AppSec Findings PT",
            "Application Security Penetration Testing Findings",
            ReconciliationType.FINDING_ID_BASED,
            true
    );

    private final String code;
    private final String displayName;
    private final String description;
    private final ReconciliationType reconciliationType;
    private final boolean defaultEnabled;

    ReportType(
            String code,
            String displayName,
            String description,
            ReconciliationType reconciliationType,
            boolean defaultEnabled
    ) {
        this.code = code;
        this.displayName = displayName;
        this.description = description;
        this.reconciliationType = reconciliationType;
        this.defaultEnabled = defaultEnabled;
    }

    public String getCode() {
        return code;
    }

    public String getRouteSlug() {
        return code.replace('_', '-');
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }

    public ReconciliationType getReconciliationType() {
        return reconciliationType;
    }

    /** Physical identity column used by this report's stage and finding tables. */
    public String getIdentityColumn() {
        return reconciliationType == ReconciliationType.FINDING_ID_BASED ? "record_id" : "uid";
    }

    public String getStageIdentityColumn() {
        return reconciliationType == ReconciliationType.FINDING_ID_BASED ? "record_id" : "source_uid";
    }

    public boolean isDefaultEnabled() {
        return defaultEnabled;
    }
}






