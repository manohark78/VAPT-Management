-- One candidate and one rollback generation per section. The import lock serializes writers.
CREATE TABLE report_publication (
    section_id varchar(64) PRIMARY KEY, candidate_id uuid, predecessor_id uuid,
    published_id uuid, rollback_id uuid
);
CREATE TABLE report_run_index (run_id uuid PRIMARY KEY, batch_id uuid NOT NULL, section_id varchar(64) NOT NULL);
CREATE INDEX report_run_batch ON report_run_index(batch_id);

DO $$
DECLARE
    s text;
    suffix text;
    busy boolean;
BEGIN
    FOREACH s IN ARRAY ARRAY['internal_va','gcp_va','wiz_va','verizon_network_pt','verizon_gcp_pt','appsec_findings_pt'] LOOP
        EXECUTE format('SELECT EXISTS (SELECT 1 FROM import_%s_batch WHERE status=''RECONCILING'')',s) INTO busy;
        IF busy THEN RAISE EXCEPTION 'Finish legacy reconciliation in % before upgrading', s; END IF;
        INSERT INTO report_publication(section_id) VALUES (s);
        FOREACH suffix IN ARRAY ARRAY['_finding','_batch_presence','_reconciliation','_finding_change'] LOOP
            EXECUTE format('CREATE TABLE candidate_%s%s (LIKE %s%s INCLUDING DEFAULTS INCLUDING INDEXES)',s,suffix,s,suffix);
        END LOOP;
        EXECUTE format('CREATE TABLE previous_%s_finding (LIKE %s_finding INCLUDING DEFAULTS INCLUDING INDEXES)',s,s);
        EXECUTE format('CREATE INDEX ON %s_stage(batch_id, %s)',s,case when s='appsec_findings_pt' then 'record_id' else 'source_uid' end);
        EXECUTE format('CREATE INDEX ON %s_remediation_action(finding_id,created_at DESC,id DESC)',s);
        FOREACH suffix IN ARRAY ARRAY['_batch_presence','_reconciliation','_finding_change'] LOOP
            EXECUTE format('ALTER VIEW %s%s_all RENAME TO %s%s_unfiltered',s,suffix,s,suffix);
            EXECUTE format('CREATE VIEW %s%s_all AS SELECT h.* FROM %s%s_unfiltered h JOIN import_%s_batch b ON b.id=h.batch_id WHERE b.status<>''ROLLED_BACK''',s,suffix,s,suffix,s);
        END LOOP;
    END LOOP;
END $$;

ALTER TABLE report_export_job ADD COLUMN rows_written bigint NOT NULL DEFAULT 0;
ALTER TABLE report_export_job DROP CONSTRAINT chk_report_export_job_status;
ALTER TABLE report_export_job ADD CONSTRAINT chk_report_export_job_status
    CHECK (status IN ('QUEUED','RUNNING','COMPLETED','FAILED','EXPIRED','CANCELLED'));
