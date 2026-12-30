-- Only static publication facts are stored. Responses, dates and approvals stay live.
CREATE FUNCTION clear_dashboard_models() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('DELETE FROM %I', TG_ARGV[0] || '_overview_totals');
    EXECUTE format('DELETE FROM %I', TG_ARGV[0] || '_ip_totals');
    RETURN NULL;
END $$;

CREATE FUNCTION refresh_dashboard_models(s text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('DELETE FROM %I',s||'_ip_totals');
    EXECUTE format('DELETE FROM %I',s||'_overview_totals');
    EXECUTE format('INSERT INTO %I SELECT * FROM %I',s||'_ip_totals',s||'_ip_groups');
    EXECUTE format('INSERT INTO %I SELECT * FROM %I',s||'_overview_totals',s||'_overview_groups');
END $$;

DO $$
DECLARE s text;
BEGIN
    FOREACH s IN ARRAY ARRAY['internal_va','gcp_va','wiz_va','verizon_network_pt','verizon_gcp_pt','appsec_findings_pt']
    LOOP
        EXECUTE format('LOCK TABLE %I IN SHARE MODE',s||'_finding');
        EXECUTE format($v$
            CREATE VIEW %1$s_ip_groups AS
            SELECT ip_address,application_name,owner_email,cm5,cm6,sum(n)::bigint n
            FROM %1$s_counts WHERE lifecycle_state='OPEN' AND nullif(trim(ip_address),'') IS NOT NULL
            GROUP BY 1,2,3,4,5
        $v$,s);
        EXECUTE format('CREATE TABLE %1$s_ip_totals AS SELECT * FROM %1$s_ip_groups WITH NO DATA',s);
        EXECUTE format($v$
            CREATE VIEW %1$s_visible_ips AS SELECT * FROM %1$s_ip_totals UNION ALL
            SELECT * FROM %1$s_ip_groups WHERE NOT EXISTS (SELECT 1 FROM %1$s_ip_totals)
        $v$,s);
        EXECUTE format($v$
            CREATE VIEW %1$s_overview_groups AS
            WITH baseline AS (
                SELECT completed_at FROM import_%1$s_batch WHERE status='COMMITTED' AND completed_at IS NOT NULL
                ORDER BY completed_at DESC,id DESC OFFSET 1 LIMIT 1
            ), changes AS (
                SELECT DISTINCT ON(e.finding_id) e.finding_id,e.event_type
                FROM %1$s_reconciliation_all e JOIN import_%1$s_batch b ON b.id=e.batch_id
                WHERE b.status='COMMITTED' AND b.completed_at>(SELECT completed_at FROM baseline)
                  AND e.event_type IN ('CLOSED','REOPENED')
                ORDER BY e.finding_id,b.completed_at,e.occurred_at
            )
            SELECT f.lifecycle_state,f.owner_email,f.cm5,f.cm6,f.application_name,f.owned_by,f.primary_owner,
                   f.sla_due_at,f.compliance_status,f.severity,f.risk_rating,
                   (b.status='COMMITTED' AND b.completed_at IS NOT NULL) AS published,
                   count(*) AS weight,
                   count(*) FILTER (WHERE b.completed_at <= (SELECT completed_at FROM baseline)
                      AND coalesce(c.event_type='CLOSED',f.lifecycle_state='OPEN')) AS prior_open
            FROM %1$s_finding f LEFT JOIN import_%1$s_batch b ON b.id=f.first_seen_batch_id
            LEFT JOIN changes c ON c.finding_id=f.id
            WHERE f.lifecycle_state<>'WITHDRAWN' GROUP BY 1,2,3,4,5,6,7,8,9,10,11,12
        $v$,s);
        EXECUTE format('CREATE TABLE %1$s_overview_totals AS SELECT * FROM %1$s_overview_groups WITH NO DATA',s);
        EXECUTE format('CREATE TRIGGER reset_models AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON %I
            FOR EACH STATEMENT EXECUTE FUNCTION clear_dashboard_models(%L)',s||'_finding',s);
        EXECUTE format('CREATE TRIGGER reset_models AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON %I
            FOR EACH STATEMENT EXECUTE FUNCTION clear_dashboard_models(%L)',s||'_reconciliation',s);
        EXECUTE format('CREATE TRIGGER reset_models AFTER UPDATE OF status,completed_at ON %I
            FOR EACH ROW WHEN ((OLD.status=''COMMITTED'' OR NEW.status=''COMMITTED'')
            AND (OLD.status IS DISTINCT FROM NEW.status OR OLD.completed_at IS DISTINCT FROM NEW.completed_at))
            EXECUTE FUNCTION clear_dashboard_models(%L)','import_'||s||'_batch',s);
        PERFORM refresh_dashboard_models(s);
    END LOOP;
END $$;
