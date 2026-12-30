-- No user IDs or grants are cached. Each bucket retains the full access key.
-- Publication, CMDB changes and rollback already call refresh_dashboard_models.
ALTER FUNCTION refresh_dashboard_models(text) RENAME TO refresh_dashboard_models_v24;

CREATE FUNCTION refresh_browse_models(s text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('DELETE FROM %I', s||'_filter_buckets');
    EXECUTE format('DELETE FROM %I', s||'_trend_buckets');
    EXECUTE format('DELETE FROM %I', s||'_summary_buckets');
    EXECUTE format($q$
        INSERT INTO %1$I
        SELECT ip_address,application_name,owner_email,cm5,cm6,
               array_agg(DISTINCT %3$I),array_agg(DISTINCT %4$I),array_agg(DISTINCT compliance_status)
        FROM %2$I WHERE lifecycle_state='OPEN' GROUP BY 1,2,3,4,5
    $q$,s||'_filter_buckets',s||'_finding',
        CASE WHEN s='appsec_findings_pt' THEN 'record_id' ELSE 'app_tag' END,
        CASE WHEN s='appsec_findings_pt' THEN 'severity' ELSE 'risk_rating' END);

    -- Bound the refresh to the eight snapshots shown by default. Older selections
    -- are read directly from the combined current/archive view.
    EXECUTE format($q$
        INSERT INTO %1$I
        SELECT p.batch_id,f.ip_address,f.application_name,f.owner_email,f.cm5,f.cm6,
               p.classification,count(*)
        FROM %2$I p JOIN %3$I f ON f.id=p.finding_id
        WHERE p.batch_id IN (SELECT id FROM %4$I WHERE status='COMMITTED' AND completed_at IS NOT NULL
                             ORDER BY report_date DESC, completed_at DESC, id DESC LIMIT 8)
        GROUP BY 1,2,3,4,5,6,7
    $q$,s||'_trend_buckets',s||'_batch_presence_all',s||'_finding','import_'||s||'_batch');

    -- Preserve the existing display rules for single-finding tags in summary charts.
    EXECUTE format($q$
        INSERT INTO %1$I
        SELECT CASE WHEN grouping(risk_rating)=0 THEN 'riskRating'
                    WHEN grouping(compliance_status)=0 THEN 'complianceStatus'
                    WHEN grouping(application_name)=0 THEN 'applicationName'
                    WHEN grouping(app_tag)=0 THEN 'appTag'
                    WHEN grouping(environment)=0 THEN 'environment'
                    WHEN grouping(risk_score)=0 THEN 'riskScore'
                    WHEN grouping(severity)=0 THEN 'severity'
                    WHEN grouping(asset)=0 THEN 'asset'
                    ELSE 'publicFacingApplication' END,
               coalesce(risk_rating,compliance_status,application_name,app_tag,environment,
                        risk_score,severity,asset,public_facing_application,'UNSPECIFIED'),sum(n)
        FROM %2$I WHERE lifecycle_state='OPEN'
        GROUP BY GROUPING SETS (risk_rating,compliance_status,application_name,app_tag,
                                environment,risk_score,severity,asset,public_facing_application)
    $q$,s||'_summary_buckets',s||'_counts');
    EXECUTE format('ANALYZE %I',s||'_trend_buckets');
    EXECUTE format('ANALYZE %I',s||'_filter_buckets');
END $$;

CREATE FUNCTION refresh_dashboard_models(s text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    PERFORM refresh_dashboard_models_v24(s);
    PERFORM refresh_browse_models(s);
END $$;

CREATE FUNCTION invalidate_browse_models() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('DELETE FROM %I',TG_ARGV[0]||'_trend_buckets');
    IF TG_TABLE_NAME = TG_ARGV[0]||'_finding' THEN
        EXECUTE format('DELETE FROM %I',TG_ARGV[0]||'_filter_buckets');
        EXECUTE format('DELETE FROM %I',TG_ARGV[0]||'_summary_buckets');
    END IF;
    RETURN NULL;
END $$;

DO $$
DECLARE s text; suffix text;
BEGIN
    FOR s IN SELECT section_id FROM report_publication ORDER BY section_id LOOP
        EXECUTE format('CREATE TABLE %I (ip_address text,application_name text,owner_email text,
            cm5 text,cm6 text,tags text[],risks text[],compliances text[])',s||'_filter_buckets');
        EXECUTE format('CREATE TABLE %I (batch_id uuid,ip_address text,application_name text,
            owner_email text,cm5 text,cm6 text,classification text,n bigint)',s||'_trend_buckets');
        EXECUTE format('CREATE TABLE %I (metric text,dimension_value text,finding_count bigint)',s||'_summary_buckets');
        FOREACH suffix IN ARRAY ARRAY['_finding','_batch_presence','_batch_presence_archive'] LOOP
            EXECUTE format('CREATE TRIGGER invalidate_browse AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE ON %I
                FOR EACH STATEMENT EXECUTE FUNCTION invalidate_browse_models(%L)',s||suffix,s);
        END LOOP;
        PERFORM refresh_browse_models(s);
    END LOOP;
END $$;
