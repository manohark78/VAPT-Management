-- Each removed search key is already a leading key of a retained B-tree.
-- Keep all PKs, uniqueness, foreign keys, and the reverse (batch-first) lookups.
DO $$
DECLARE
    section text;
    secondary_key text;
    secondary_index text;
BEGIN
    FOR section IN SELECT section_id FROM report_publication LOOP
        -- (lifecycle_state, risk_rating, updated_at)
        EXECUTE format('DROP INDEX IF EXISTS %I', 'idx_' || section || '_finding_state');
        -- (batch_id, event_type, occurred_at)
        EXECUTE format('DROP INDEX IF EXISTS %I', 'idx_' || section || '_recon_batch_type');
        -- UNIQUE (finding_id, batch_id, field_name)
        EXECUTE format('DROP INDEX IF EXISTS %I', 'idx_' || section || '_change_finding_batch');
        -- PK (finding_id, batch_id) already finds at most one row. Read classification from it.
        EXECUTE format('DROP INDEX IF EXISTS %I', 'idx_' || section || '_presence_lookup_perf');
        -- The unique identity B-tree also supports equality lookups.
        EXECUTE format('DROP INDEX IF EXISTS %I', 'idx_' || section ||
            CASE WHEN section='appsec_findings_pt' THEN '_finding_rec_hash_v5' ELSE '_finding_uid_hash_v5' END);
        -- Only one identity is populated per source. Preserve uniqueness without indexing empty keys.
        secondary_key := CASE WHEN section='appsec_findings_pt' THEN 'uid' ELSE 'record_id' END;
        secondary_index := 'uq_' || section || '_finding_' || secondary_key;
        EXECUTE format('DROP INDEX %I', secondary_index);
        EXECUTE format('CREATE UNIQUE INDEX %I ON %I (%I) WHERE %I IS NOT NULL',
            secondary_index, section || '_finding', secondary_key, secondary_key);
    END LOOP;
END $$;
