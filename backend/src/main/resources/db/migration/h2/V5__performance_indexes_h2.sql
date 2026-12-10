-- V5__performance_indexes_h2.sql
-- Additional composite indexes for data-tab pagination, dashboard filters, and enrichment lineage across all 6 report types.

CREATE INDEX idx_internal_va_finding_updated_v5 ON internal_va_finding(updated_at DESC, id);
CREATE INDEX idx_internal_va_finding_app_env_v5 ON internal_va_finding(application_name, environment, compliance_status);
CREATE INDEX idx_internal_va_enrichment_run_v5 ON internal_va_enrichment_lineage(run_id, source_row_number);

CREATE INDEX idx_gcp_va_finding_updated_v5 ON gcp_va_finding(updated_at DESC, id);
CREATE INDEX idx_gcp_va_finding_app_env_v5 ON gcp_va_finding(application_name, environment, compliance_status);
CREATE INDEX idx_gcp_va_enrichment_run_v5 ON gcp_va_enrichment_lineage(run_id, source_row_number);

CREATE INDEX idx_wiz_va_finding_updated_v5 ON wiz_va_finding(updated_at DESC, id);
CREATE INDEX idx_wiz_va_finding_app_env_v5 ON wiz_va_finding(application_name, environment, compliance_status);
CREATE INDEX idx_wiz_va_enrichment_run_v5 ON wiz_va_enrichment_lineage(run_id, source_row_number);

CREATE INDEX idx_verizon_network_pt_finding_updated_v5 ON verizon_network_pt_finding(updated_at DESC, id);
CREATE INDEX idx_verizon_network_pt_finding_app_env_v5 ON verizon_network_pt_finding(application_name, environment, compliance_status);
CREATE INDEX idx_verizon_network_pt_enrichment_run_v5 ON verizon_network_pt_enrichment_lineage(run_id, source_row_number);

CREATE INDEX idx_verizon_gcp_pt_finding_updated_v5 ON verizon_gcp_pt_finding(updated_at DESC, id);
CREATE INDEX idx_verizon_gcp_pt_finding_app_env_v5 ON verizon_gcp_pt_finding(application_name, environment, compliance_status);
CREATE INDEX idx_verizon_gcp_pt_enrichment_run_v5 ON verizon_gcp_pt_enrichment_lineage(run_id, source_row_number);

CREATE INDEX idx_appsec_findings_pt_finding_updated_v5 ON appsec_findings_pt_finding(updated_at DESC, id);
CREATE INDEX idx_appsec_findings_pt_finding_sev_v5 ON appsec_findings_pt_finding(lifecycle_state, severity);
CREATE INDEX idx_appsec_findings_pt_enrichment_run_v5 ON appsec_findings_pt_enrichment_lineage(run_id, source_row_number);
