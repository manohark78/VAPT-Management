ALTER TABLE finding_reconciliation_run ADD COLUMN last_source_row_number INTEGER NOT NULL DEFAULT 0;
ALTER TABLE finding_reconciliation_run ADD COLUMN reconciliation_phase VARCHAR(16) NOT NULL DEFAULT 'SOURCE';
ALTER TABLE finding_reconciliation_run ADD COLUMN last_missing_finding_id UUID;
ALTER TABLE finding_reconciliation_run ADD CONSTRAINT chk_finding_reconciliation_phase
    CHECK (reconciliation_phase IN ('SOURCE','MISSING','COMPLETE'));
CREATE INDEX idx_finding_reconciliation_missing ON finding(report_section_id, lifecycle_state, id);
