-- Keep all scope and dashboard axes. Summary counts must remain additive even for overlapping grants.
CREATE FUNCTION invalidate_report_totals() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('DELETE FROM %I', TG_TABLE_NAME || '_totals');
    RETURN NULL;
END $$;

DO $$
DECLARE
    s text;
    axes text := 'lifecycle_state,ip_address,application_name,owner_email,cm5,cm6,app_tag,risk_rating,compliance_status,environment,risk_score,severity,asset,public_facing_application';
BEGIN
    FOREACH s IN ARRAY ARRAY['internal_va','gcp_va','wiz_va','verizon_network_pt','verizon_gcp_pt','appsec_findings_pt']
    LOOP
        EXECUTE format('CREATE INDEX %I ON %I (updated_at DESC,id ASC) WHERE lifecycle_state=''OPEN''',
                        s||'_open_paging',s||'_finding');
        EXECUTE format('CREATE VIEW %I AS SELECT %s FROM %I WHERE lifecycle_state<>''WITHDRAWN''',
                        s||'_axes',axes,s||'_finding');
        -- High-cardinality scanner titles can produce one separate tag per finding. Keep
        -- frequent tags and group singletons on large reports. Exact tag filters read live rows.
        EXECUTE format($view$
            CREATE VIEW %I AS
            SELECT lifecycle_state,ip_address,application_name,owner_email,cm5,cm6,
                   CASE WHEN frequency=1 AND size>1000 AND app_tag IS NOT NULL
                        THEN 'Other single-finding tags' ELSE app_tag END AS app_tag,
                   risk_rating,compliance_status,environment,risk_score,severity,asset,public_facing_application,count(*) AS n
            FROM (SELECT *,count(*) over(partition by lifecycle_state,app_tag) frequency,
                         count(*) over(partition by lifecycle_state) size FROM %I) x
            GROUP BY 1,2,3,4,5,6,7,8,9,10,11,12,13,14
        $view$,s||'_grouped',s||'_axes');
        EXECUTE format('CREATE TABLE %I AS SELECT * FROM %I WITH NO DATA',s||'_finding_totals',s||'_grouped');
        EXECUTE format('CREATE TRIGGER reset_totals AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON %I
                        FOR EACH STATEMENT EXECUTE FUNCTION invalidate_report_totals()',s||'_finding');
        -- Existing rows before the first publication, manual corrections and rollback fall back to live values.
        EXECUTE format('CREATE VIEW %I AS SELECT * FROM %I UNION ALL SELECT *,1::bigint FROM %I
                         WHERE NOT EXISTS (SELECT 1 FROM %I)',s||'_counts',s||'_finding_totals',s||'_axes',s||'_finding_totals');
    END LOOP;
END $$;
