-- Supports the scoped AppTag + risk group lookup used by bulk remediation.
CREATE INDEX IF NOT EXISTS idx_internal_va_open_remediation_group
    ON internal_va_finding (lower(app_tag), lower(risk_rating)) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_gcp_va_open_remediation_group
    ON gcp_va_finding (lower(app_tag), lower(risk_rating)) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_wiz_va_open_remediation_group
    ON wiz_va_finding (lower(app_tag), lower(risk_rating)) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_verizon_network_pt_open_remediation_group
    ON verizon_network_pt_finding (lower(app_tag), lower(risk_rating)) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_verizon_gcp_pt_open_remediation_group
    ON verizon_gcp_pt_finding (lower(app_tag), lower(risk_rating)) WHERE lifecycle_state = 'OPEN';
CREATE INDEX IF NOT EXISTS idx_appsec_findings_pt_open_remediation_group
    ON appsec_findings_pt_finding (lower(record_id), lower(severity)) WHERE lifecycle_state = 'OPEN';
