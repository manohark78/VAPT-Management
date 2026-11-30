-- Durable checkpoints for the operator-triggered, bounded V17 observation copy and parity scan.
-- V17 remains schema-only; this table is not populated and no data is copied by Flyway.
CREATE TABLE observation_backfill_progress (
    report_section_id VARCHAR(50) PRIMARY KEY,
    copy_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    copy_cursor UUID,
    copied_rows BIGINT NOT NULL DEFAULT 0,
    copy_attempts INTEGER NOT NULL DEFAULT 0,
    copy_updated_at TIMESTAMP WITH TIME ZONE,
    copy_completed_at TIMESTAMP WITH TIME ZONE,
    verification_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    verification_cursor UUID,
    verified_rows BIGINT NOT NULL DEFAULT 0,
    missing_rows BIGINT NOT NULL DEFAULT 0,
    mismatched_rows BIGINT NOT NULL DEFAULT 0,
    extra_rows BIGINT NOT NULL DEFAULT 0,
    verification_attempts INTEGER NOT NULL DEFAULT 0,
    verification_updated_at TIMESTAMP WITH TIME ZONE,
    verification_completed_at TIMESTAMP WITH TIME ZONE,
    last_failure_code VARCHAR(80),
    CONSTRAINT chk_observation_copy_status CHECK (copy_status IN ('PENDING', 'RUNNING', 'COMPLETE', 'FAILED')),
    CONSTRAINT chk_observation_verification_status CHECK
        (verification_status IN ('PENDING', 'RUNNING', 'VERIFIED', 'MISMATCH', 'FAILED'))
);
