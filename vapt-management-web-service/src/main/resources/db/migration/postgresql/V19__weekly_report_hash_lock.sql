-- Preserve the same-day retry guard. A later snapshot may have identical bytes.
-- The existing nullable hash_lock releases cancelled, failed and rolled-back uploads.
DO $$
DECLARE
    section text;
    batch_table text;
BEGIN
    FOREACH section IN ARRAY ARRAY['internal_va','gcp_va','wiz_va','verizon_network_pt','verizon_gcp_pt','appsec_findings_pt'] LOOP
        batch_table := 'import_' || section || '_batch';
        EXECUTE format('ALTER TABLE %I DROP CONSTRAINT %I, ADD CONSTRAINT %I UNIQUE(report_date, hash_lock)',
            batch_table, batch_table || '_hash_lock_key', batch_table || '_date_hash_lock_key');
    END LOOP;
END $$;
