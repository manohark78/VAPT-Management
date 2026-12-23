DO $$
DECLARE
    comment_table TEXT;
    index_name TEXT;
BEGIN
    FOREACH comment_table IN ARRAY ARRAY[
        'internal_va_comment',
        'gcp_va_comment',
        'wiz_va_comment',
        'verizon_network_pt_comment',
        'verizon_gcp_pt_comment',
        'appsec_findings_pt_comment'
    ] LOOP
        EXECUTE format('ALTER TABLE %I ADD COLUMN version BIGINT NOT NULL DEFAULT 0', comment_table);
        EXECUTE format('ALTER TABLE %I ADD COLUMN idempotency_key UUID', comment_table);
        index_name := 'uq_comment_idem_' || left(comment_table, 32);
        EXECUTE format(
            'CREATE UNIQUE INDEX %I ON %I (actor_user_id, idempotency_key) WHERE idempotency_key IS NOT NULL',
            index_name, comment_table
        );
    END LOOP;

    FOREACH comment_table IN ARRAY ARRAY[
        'internal_va_rca',
        'gcp_va_rca',
        'wiz_va_rca',
        'verizon_network_pt_rca',
        'verizon_gcp_pt_rca',
        'appsec_findings_pt_rca'
    ] LOOP
        index_name := 'uq_rca_active_reopen_' || left(comment_table, 25);
        EXECUTE format(
            'CREATE UNIQUE INDEX %I ON %I (reopen_event_id) WHERE status IN (''PENDING'',''APPROVED'')',
            index_name, comment_table
        );
    END LOOP;
END $$;

ALTER TABLE report_export_job
    ADD COLUMN heartbeat_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN expires_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE report_export_job DROP CONSTRAINT chk_report_export_job_status;
ALTER TABLE report_export_job
    ADD CONSTRAINT chk_report_export_job_status
    CHECK (status IN ('QUEUED','RUNNING','COMPLETED','FAILED','EXPIRED'));
