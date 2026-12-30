-- V20 created empty summary tables. Existing installations otherwise read the entire
-- findings table until their next upload. Backfill once without changing any publication.
DO $$
DECLARE s text;
BEGIN
    FOREACH s IN ARRAY ARRAY['internal_va','gcp_va','wiz_va','verizon_network_pt','verizon_gcp_pt','appsec_findings_pt']
    LOOP
        EXECUTE format('LOCK TABLE %I IN SHARE MODE',s||'_finding');
        EXECUTE format('INSERT INTO %I SELECT * FROM %I WHERE NOT EXISTS (SELECT 1 FROM %I)',
                        s||'_finding_totals',s||'_grouped',s||'_finding_totals');
        EXECUTE format('ANALYZE %I',s||'_finding_totals');
    END LOOP;
END $$;
