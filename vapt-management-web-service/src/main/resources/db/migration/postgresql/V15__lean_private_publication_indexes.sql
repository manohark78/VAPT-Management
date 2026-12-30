-- Private publication tables have one snapshot at a time and do not serve dashboard reads.
-- Retain primary and unique indexes for identity checks, checkpoint lookups and constraints.
DO $$
DECLARE
    index_to_drop record;
BEGIN
    FOR index_to_drop IN
        SELECT ns.nspname AS schema_name, idx.relname AS index_name
        FROM pg_index ix
        JOIN pg_class tbl ON tbl.oid = ix.indrelid
        JOIN pg_class idx ON idx.oid = ix.indexrelid
        JOIN pg_namespace ns ON ns.oid = tbl.relnamespace
        CROSS JOIN report_publication p
        WHERE ns.nspname = current_schema()
          AND NOT ix.indisunique
          AND tbl.relname IN ('previous_' || p.section_id || '_finding',
                              'candidate_' || p.section_id || '_finding',
                              'candidate_' || p.section_id || '_batch_presence',
                              'candidate_' || p.section_id || '_reconciliation',
                              'candidate_' || p.section_id || '_finding_change')
    LOOP
        EXECUTE format('DROP INDEX %I.%I', index_to_drop.schema_name, index_to_drop.index_name);
    END LOOP;
END $$;
