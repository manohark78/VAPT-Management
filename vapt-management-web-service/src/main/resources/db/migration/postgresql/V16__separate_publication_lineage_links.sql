-- Keep wide enrichment evidence immutable. Publication writes one narrow link per source row.
-- Preserve the original SELECT interface and the links already stored on historical rows.
DO $$
DECLARE
    section text;
BEGIN
    FOR section IN SELECT section_id FROM report_publication LOOP
        EXECUTE format('ALTER TABLE %I RENAME TO %I',
            section || '_enrichment_lineage', section || '_enrichment_lineage_rows');
        EXECUTE format('CREATE TABLE %I (
                batch_id uuid NOT NULL REFERENCES %I(id) ON DELETE CASCADE,
                source_row_number integer NOT NULL,
                finding_id uuid REFERENCES %I(id) ON DELETE SET NULL,
                PRIMARY KEY (batch_id, source_row_number))',
            section || '_enrichment_links', 'import_' || section || '_batch', section || '_finding');
        EXECUTE format('CREATE INDEX ON %I (finding_id)', section || '_enrichment_links');
        EXECUTE format('CREATE VIEW %I AS
            SELECT r.id, r.batch_id, r.run_id, coalesce(l.finding_id, r.finding_id) AS finding_id,
                   r.source_row_number, r.target_ordinal, r.original_target, r.target_type,
                   r.target_match_status, r.match_reason, r.match_method, r.application_display,
                   r.application_name_status, r.owner_resolution_status, r.application_resolution_status,
                   r.enriched_values, r.candidate_details, r.cmdb_versions_used, r.created_at
            FROM %I r LEFT JOIN %I l USING (batch_id, source_row_number)',
            section || '_enrichment_lineage', section || '_enrichment_lineage_rows', section || '_enrichment_links');
    END LOOP;
END $$;
