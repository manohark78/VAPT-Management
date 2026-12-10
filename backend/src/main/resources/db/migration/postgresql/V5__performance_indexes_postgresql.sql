-- V5__performance_indexes_postgresql.sql
-- PostgreSQL-optimized partial, covering, and hash indexes across all 6 report types.

CREATE INDEX IF NOT EXISTS idx_internal_va_finding_open_v5 ON internal_va_finding(lifecycle_state, risk_rating, compliance_status) INCLUDE (application_name, ip_address) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_internal_va_finding_uid_hash_v5 ON internal_va_finding USING hash(uid);
CREATE INDEX IF NOT EXISTS idx_internal_va_finding_updated_v5 ON internal_va_finding(updated_at DESC, id);
CREATE INDEX IF NOT EXISTS idx_internal_va_enrichment_run_v5 ON internal_va_enrichment_lineage(run_id, source_row_number);

CREATE INDEX IF NOT EXISTS idx_gcp_va_finding_open_v5 ON gcp_va_finding(lifecycle_state, risk_rating, compliance_status) INCLUDE (application_name, ip_address) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_gcp_va_finding_uid_hash_v5 ON gcp_va_finding USING hash(uid);
CREATE INDEX IF NOT EXISTS idx_gcp_va_finding_updated_v5 ON gcp_va_finding(updated_at DESC, id);
CREATE INDEX IF NOT EXISTS idx_gcp_va_enrichment_run_v5 ON gcp_va_enrichment_lineage(run_id, source_row_number);

CREATE INDEX IF NOT EXISTS idx_wiz_va_finding_open_v5 ON wiz_va_finding(lifecycle_state, risk_rating, compliance_status) INCLUDE (application_name, ip_address) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_wiz_va_finding_uid_hash_v5 ON wiz_va_finding USING hash(uid);
CREATE INDEX IF NOT EXISTS idx_wiz_va_finding_updated_v5 ON wiz_va_finding(updated_at DESC, id);
CREATE INDEX IF NOT EXISTS idx_wiz_va_enrichment_run_v5 ON wiz_va_enrichment_lineage(run_id, source_row_number);

CREATE INDEX IF NOT EXISTS idx_verizon_network_pt_finding_open_v5 ON verizon_network_pt_finding(lifecycle_state, risk_rating, compliance_status) INCLUDE (application_name, ip_address) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_verizon_network_pt_finding_uid_hash_v5 ON verizon_network_pt_finding USING hash(uid);
CREATE INDEX IF NOT EXISTS idx_verizon_network_pt_finding_updated_v5 ON verizon_network_pt_finding(updated_at DESC, id);
CREATE INDEX IF NOT EXISTS idx_verizon_network_pt_enrichment_run_v5 ON verizon_network_pt_enrichment_lineage(run_id, source_row_number);

CREATE INDEX IF NOT EXISTS idx_verizon_gcp_pt_finding_open_v5 ON verizon_gcp_pt_finding(lifecycle_state, risk_rating, compliance_status) INCLUDE (application_name, ip_address) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_verizon_gcp_pt_finding_uid_hash_v5 ON verizon_gcp_pt_finding USING hash(uid);
CREATE INDEX IF NOT EXISTS idx_verizon_gcp_pt_finding_updated_v5 ON verizon_gcp_pt_finding(updated_at DESC, id);
CREATE INDEX IF NOT EXISTS idx_verizon_gcp_pt_enrichment_run_v5 ON verizon_gcp_pt_enrichment_lineage(run_id, source_row_number);

CREATE INDEX IF NOT EXISTS idx_appsec_findings_pt_finding_open_v5 ON appsec_findings_pt_finding(lifecycle_state, severity) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_appsec_findings_pt_finding_rec_hash_v5 ON appsec_findings_pt_finding USING hash(record_id);
CREATE INDEX IF NOT EXISTS idx_appsec_findings_pt_finding_updated_v5 ON appsec_findings_pt_finding(updated_at DESC, id);
CREATE INDEX IF NOT EXISTS idx_appsec_findings_pt_enrichment_run_v5 ON appsec_findings_pt_enrichment_lineage(run_id, source_row_number);
