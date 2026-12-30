-- Page reads probe one batch and finding together, including archived history.
DO $$
DECLARE
    section text;
BEGIN
    FOR section IN SELECT section_id FROM report_publication LOOP
        EXECUTE format('CREATE INDEX %I ON %I (batch_id, finding_id)',
                       'idx_' || section || '_presence_archive_page', section || '_batch_presence_archive');
        -- The leading key still supports batch-only reads.
        EXECUTE format('DROP INDEX IF EXISTS %I', 'idx_' || section || '_batch_presence_archive_batch');
    END LOOP;
END $$;
