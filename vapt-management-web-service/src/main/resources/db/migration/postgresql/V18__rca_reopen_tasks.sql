-- Each committed REOPENED event is itself an RCA task until approved.
-- The RCA foreign key references live events, so retain these rows across archival.
DO $$
DECLARE
    report text;
BEGIN
    FOREACH report IN ARRAY ARRAY[
        'internal_va', 'gcp_va', 'wiz_va', 'verizon_network_pt', 'verizon_gcp_pt', 'appsec_findings_pt'
    ] LOOP
        EXECUTE format($restore$
            WITH restored AS (
                DELETE FROM %1$I WHERE event_type='REOPENED'
                RETURNING id, finding_id, batch_id, event_type, classification, occurred_at,
                          actor_user_id, details, old_state, new_state
            )
            INSERT INTO %2$I (id, finding_id, batch_id, event_type, classification, occurred_at,
                             actor_user_id, details, old_state, new_state)
            SELECT * FROM restored
        $restore$, report || '_reconciliation_archive', report || '_reconciliation');
        EXECUTE format('CREATE INDEX %I ON %I (occurred_at, id) WHERE event_type=''REOPENED''',
                       report || '_rca_reopens', report || '_reconciliation');
        EXECUTE format('CREATE INDEX %I ON %I (reopen_event_id, submitted_at DESC, id DESC)',
                       report || '_rca_latest', report || '_rca');
    END LOOP;
END $$;
