-- One row per distinct combination of access keys, display names and dashboard filters.
-- Exact tag queries keep using live findings because tags are high-cardinality.
DO $$
DECLARE s text;
BEGIN
    FOREACH s IN ARRAY ARRAY['internal_va','gcp_va','wiz_va','verizon_network_pt','verizon_gcp_pt','appsec_findings_pt']
    LOOP
        EXECUTE format('LOCK TABLE %I IN SHARE MODE',s||'_finding');
        EXECUTE format($v$
            CREATE VIEW %1$s_coverage_groups AS
            SELECT lifecycle_state,ip_address,application_name,owner_email,cm5,cm6,owned_by,primary_owner,
                   risk_rating,severity,compliance_status,environment,asset,public_facing_application,
                   NULL::text AS app_tag,count(*) AS weight
            FROM %1$s_finding WHERE lifecycle_state<>'WITHDRAWN'
            GROUP BY 1,2,3,4,5,6,7,8,9,10,11,12,13,14
        $v$,s);
        EXECUTE format('CREATE TABLE %1$s_coverage_totals AS SELECT * FROM %1$s_coverage_groups',s);
        EXECUTE format('ANALYZE %I',s||'_coverage_totals');
        -- Match the two overlap expressions in FindingScope, preserving OR semantics.
        EXECUTE format($idx$
            CREATE INDEX ON %I USING gin
                ((array['ip:'||lower(ip_address),'app:'||lower(application_name)]),
                 (array[lower(trim(owner_email)),lower(trim(cm5)),lower(trim(cm6))]))
        $idx$,s||'_finding_totals');
        EXECUTE format('ANALYZE %I',s||'_finding_totals');
    END LOOP;
END $$;

CREATE OR REPLACE FUNCTION clear_dashboard_models() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('DELETE FROM %I', TG_ARGV[0] || '_overview_totals');
    EXECUTE format('DELETE FROM %I', TG_ARGV[0] || '_ip_totals');
    EXECUTE format('DELETE FROM %I', TG_ARGV[0] || '_coverage_totals');
    RETURN NULL;
END $$;

CREATE OR REPLACE FUNCTION refresh_dashboard_models(s text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('DELETE FROM %I',s||'_ip_totals');
    EXECUTE format('DELETE FROM %I',s||'_overview_totals');
    EXECUTE format('DELETE FROM %I',s||'_coverage_totals');
    EXECUTE format('INSERT INTO %I SELECT * FROM %I',s||'_coverage_totals',s||'_coverage_groups');
    -- Reuse the grouped rows for Comments instead of scanning findings again.
    EXECUTE format($q$
        INSERT INTO %1$I
        SELECT ip_address,application_name,owner_email,cm5,cm6,sum(weight)::bigint
        FROM %2$I WHERE lifecycle_state='OPEN' AND nullif(trim(ip_address),'') IS NOT NULL
        GROUP BY 1,2,3,4,5
    $q$,s||'_ip_totals',s||'_coverage_totals');
    EXECUTE format('INSERT INTO %I SELECT * FROM %I',s||'_overview_totals',s||'_overview_groups');
END $$;
