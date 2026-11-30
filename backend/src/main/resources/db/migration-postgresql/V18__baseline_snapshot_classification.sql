-- The first committed snapshot for a report section establishes its baseline.
ALTER TABLE finding_reconciliation_run ADD COLUMN baseline_findings BIGINT NOT NULL DEFAULT 0;

ALTER TABLE finding_observation DROP CONSTRAINT chk_finding_observation_classification;
ALTER TABLE finding_observation ADD CONSTRAINT chk_finding_observation_classification
    CHECK (classification IN ('BASELINE', 'NEW', 'EXISTING_OPEN', 'EXISTING_CLOSED', 'REOPENED',
        'RETURNED_UNRESOLVED', 'UNMATCHED_IDENTITY', 'MISSING_FROM_COMPLETE_SNAPSHOT'));

ALTER TABLE finding_event DROP CONSTRAINT chk_finding_event_type;
ALTER TABLE finding_event ADD CONSTRAINT chk_finding_event_type CHECK (event_type IN
    ('BASELINE', 'NEW', 'EXISTING_OPEN', 'EXISTING_CLOSED', 'REOPENED', 'RETURNED_UNRESOLVED',
     'MISSING_FROM_COMPLETE_SNAPSHOT', 'CLOSED', 'RCA_SUBMITTED', 'RCA_APPROVED', 'RCA_REJECTED'));

ALTER TABLE internal_va_observation DROP CONSTRAINT chk_internal_va_obs_class;
ALTER TABLE internal_va_observation ADD CONSTRAINT chk_internal_va_obs_class CHECK (classification IN
    ('BASELINE', 'NEW', 'EXISTING_OPEN', 'EXISTING_CLOSED', 'REOPENED', 'RETURNED_UNRESOLVED',
     'UNMATCHED_IDENTITY', 'MISSING_FROM_COMPLETE_SNAPSHOT'));
ALTER TABLE gcp_va_observation DROP CONSTRAINT chk_gcp_va_obs_class;
ALTER TABLE gcp_va_observation ADD CONSTRAINT chk_gcp_va_obs_class CHECK (classification IN
    ('BASELINE', 'NEW', 'EXISTING_OPEN', 'EXISTING_CLOSED', 'REOPENED', 'RETURNED_UNRESOLVED',
     'UNMATCHED_IDENTITY', 'MISSING_FROM_COMPLETE_SNAPSHOT'));
ALTER TABLE wiz_va_observation DROP CONSTRAINT chk_wiz_va_obs_class;
ALTER TABLE wiz_va_observation ADD CONSTRAINT chk_wiz_va_obs_class CHECK (classification IN
    ('BASELINE', 'NEW', 'EXISTING_OPEN', 'EXISTING_CLOSED', 'REOPENED', 'RETURNED_UNRESOLVED',
     'UNMATCHED_IDENTITY', 'MISSING_FROM_COMPLETE_SNAPSHOT'));
ALTER TABLE appsec_findings_observation DROP CONSTRAINT chk_appsec_obs_class;
ALTER TABLE appsec_findings_observation ADD CONSTRAINT chk_appsec_obs_class CHECK (classification IN
    ('BASELINE', 'NEW', 'EXISTING_OPEN', 'EXISTING_CLOSED', 'REOPENED', 'RETURNED_UNRESOLVED',
     'UNMATCHED_IDENTITY', 'MISSING_FROM_COMPLETE_SNAPSHOT'));
ALTER TABLE verizon_network_pt_observation DROP CONSTRAINT chk_vnet_pt_obs_class;
ALTER TABLE verizon_network_pt_observation ADD CONSTRAINT chk_vnet_pt_obs_class CHECK (classification IN
    ('BASELINE', 'NEW', 'EXISTING_OPEN', 'EXISTING_CLOSED', 'REOPENED', 'RETURNED_UNRESOLVED',
     'UNMATCHED_IDENTITY', 'MISSING_FROM_COMPLETE_SNAPSHOT'));
ALTER TABLE verizon_gcp_pt_observation DROP CONSTRAINT chk_vgcp_pt_obs_class;
ALTER TABLE verizon_gcp_pt_observation ADD CONSTRAINT chk_vgcp_pt_obs_class CHECK (classification IN
    ('BASELINE', 'NEW', 'EXISTING_OPEN', 'EXISTING_CLOSED', 'REOPENED', 'RETURNED_UNRESOLVED',
     'UNMATCHED_IDENTITY', 'MISSING_FROM_COMPLETE_SNAPSHOT'));
