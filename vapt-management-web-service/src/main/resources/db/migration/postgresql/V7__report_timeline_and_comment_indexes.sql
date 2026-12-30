-- Supports the committed snapshot timeline ordered by report date.
CREATE INDEX idx_internal_va_batch_report_timeline
    ON import_internal_va_batch (status, report_date ASC, completed_at ASC, id ASC);
CREATE INDEX idx_gcp_va_batch_report_timeline
    ON import_gcp_va_batch (status, report_date ASC, completed_at ASC, id ASC);
CREATE INDEX idx_wiz_va_batch_report_timeline
    ON import_wiz_va_batch (status, report_date ASC, completed_at ASC, id ASC);
CREATE INDEX idx_verizon_network_pt_batch_report_timeline
    ON import_verizon_network_pt_batch (status, report_date ASC, completed_at ASC, id ASC);
CREATE INDEX idx_verizon_gcp_pt_batch_report_timeline
    ON import_verizon_gcp_pt_batch (status, report_date ASC, completed_at ASC, id ASC);
CREATE INDEX idx_appsec_findings_pt_batch_report_timeline
    ON import_appsec_findings_pt_batch (status, report_date ASC, completed_at ASC, id ASC);

-- Latest-comment reads filter out deleted comments, then order by timestamp and ID.
CREATE INDEX idx_internal_va_comment_latest_active
    ON internal_va_comment (finding_id, created_at DESC, id DESC)
    WHERE deleted = false;
CREATE INDEX idx_gcp_va_comment_latest_active
    ON gcp_va_comment (finding_id, created_at DESC, id DESC)
    WHERE deleted = false;
CREATE INDEX idx_wiz_va_comment_latest_active
    ON wiz_va_comment (finding_id, created_at DESC, id DESC)
    WHERE deleted = false;
CREATE INDEX idx_verizon_network_pt_comment_latest_active
    ON verizon_network_pt_comment (finding_id, created_at DESC, id DESC)
    WHERE deleted = false;
CREATE INDEX idx_verizon_gcp_pt_comment_latest_active
    ON verizon_gcp_pt_comment (finding_id, created_at DESC, id DESC)
    WHERE deleted = false;
CREATE INDEX idx_appsec_findings_pt_comment_latest_active
    ON appsec_findings_pt_comment (finding_id, created_at DESC, id DESC)
    WHERE deleted = false;
