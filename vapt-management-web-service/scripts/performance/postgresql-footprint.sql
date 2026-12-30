-- Read-only Phase 8 footprint snapshot. Run only after the six-table schema exists.
SELECT
    c.relname AS table_name,
    pg_relation_size(c.oid) AS table_bytes,
    pg_indexes_size(c.oid) AS index_bytes,
    pg_total_relation_size(c.oid) AS total_bytes,
    COALESCE(s.n_live_tup, 0) AS estimated_live_rows
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
LEFT JOIN pg_stat_user_tables s ON s.relid = c.oid
WHERE n.nspname = current_schema()
  AND c.relkind = 'r'
  AND c.relname IN (
      'internal_va_observation', 'gcp_va_observation', 'wiz_va_observation',
      'appsec_findings_observation', 'verizon_network_pt_observation',
      'verizon_gcp_pt_observation'
  )
ORDER BY c.relname;

-- Representative Data-page plan. Replace the table/report section and filters
-- with the exact API request under test. EXPLAIN does not execute the query.
EXPLAIN (COSTS, VERBOSE, FORMAT JSON)
SELECT o.id
FROM internal_va_observation o
JOIN import_batch b ON b.id = o.import_batch_id
WHERE o.report_section_id = 'INTERNAL_VA_BRINQA'
  AND b.is_active = TRUE
ORDER BY o.observed_at DESC, o.id ASC
LIMIT 25 OFFSET 0;

-- Capture the measured plan separately only when safe on the prepared test DB:
-- EXPLAIN (ANALYZE, BUFFERS, WAL, FORMAT JSON) <same query>;
