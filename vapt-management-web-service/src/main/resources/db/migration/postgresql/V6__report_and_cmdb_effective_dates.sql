ALTER TABLE import_internal_va_batch ADD COLUMN report_date DATE;
ALTER TABLE import_gcp_va_batch ADD COLUMN report_date DATE;
ALTER TABLE import_wiz_va_batch ADD COLUMN report_date DATE;
ALTER TABLE import_verizon_network_pt_batch ADD COLUMN report_date DATE;
ALTER TABLE import_verizon_gcp_pt_batch ADD COLUMN report_date DATE;
ALTER TABLE import_appsec_findings_pt_batch ADD COLUMN report_date DATE;

ALTER TABLE cmdb_import_batch ADD COLUMN effective_date DATE;

-- Preserve a useful historical date for batches created before date selection was available.
UPDATE import_internal_va_batch SET report_date = COALESCE(completed_at, created_at)::date WHERE report_date IS NULL;
UPDATE import_gcp_va_batch SET report_date = COALESCE(completed_at, created_at)::date WHERE report_date IS NULL;
UPDATE import_wiz_va_batch SET report_date = COALESCE(completed_at, created_at)::date WHERE report_date IS NULL;
UPDATE import_verizon_network_pt_batch SET report_date = COALESCE(completed_at, created_at)::date WHERE report_date IS NULL;
UPDATE import_verizon_gcp_pt_batch SET report_date = COALESCE(completed_at, created_at)::date WHERE report_date IS NULL;
UPDATE import_appsec_findings_pt_batch SET report_date = COALESCE(completed_at, created_at)::date WHERE report_date IS NULL;
UPDATE cmdb_import_batch SET effective_date = created_at::date WHERE effective_date IS NULL;
