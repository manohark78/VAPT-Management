-- Keep batch metadata, hash locks, imported records and history independently of source bytes.
DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['cmdb_import_batch','import_internal_va_batch','import_gcp_va_batch',
        'import_wiz_va_batch','import_verizon_network_pt_batch','import_verizon_gcp_pt_batch','import_appsec_findings_pt_batch']
    LOOP
        EXECUTE format('ALTER TABLE %I ADD COLUMN source_purged_at timestamptz',t);
        EXECUTE format('CREATE INDEX ON %I (completed_at) WHERE source_purged_at IS NULL',t);
    END LOOP;
END $$;
