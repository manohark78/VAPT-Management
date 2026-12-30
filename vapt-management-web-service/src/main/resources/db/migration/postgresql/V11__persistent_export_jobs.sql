CREATE TABLE report_export_job (
    id UUID PRIMARY KEY,
    report_type VARCHAR(80) NOT NULL,
    requested_by VARCHAR(255) NOT NULL,
    actor_role VARCHAR(30) NOT NULL,
    status VARCHAR(20) NOT NULL,
    ip_address VARCHAR(255), application_name VARCHAR(500), app_tag VARCHAR(500), risk_rating VARCHAR(100),
    compliance VARCHAR(100), environment VARCHAR(255), query_text VARCHAR(2000), severity VARCHAR(100),
    sort_field VARCHAR(100), sort_direction VARCHAR(10),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE,
    completed_at TIMESTAMP WITH TIME ZONE,
    file_path VARCHAR(2000), error_message VARCHAR(2000),
    CONSTRAINT chk_report_export_job_status CHECK (status IN ('QUEUED','RUNNING','COMPLETED','FAILED'))
);
CREATE INDEX idx_report_export_job_queue ON report_export_job(status, created_at);
CREATE INDEX idx_report_export_job_owner ON report_export_job(requested_by, created_at DESC);
