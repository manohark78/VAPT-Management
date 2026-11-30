ALTER TABLE finding_observation ADD COLUMN enrichment_run_id UUID;
ALTER TABLE finding_observation ADD CONSTRAINT fk_finding_obs_enrichment_run
    FOREIGN KEY (enrichment_run_id) REFERENCES enrichment_run(id) ON DELETE SET NULL;

ALTER TABLE internal_va_observation ADD COLUMN enrichment_run_id UUID;
ALTER TABLE internal_va_observation ADD CONSTRAINT fk_internal_obs_enrichment_run
    FOREIGN KEY (enrichment_run_id) REFERENCES enrichment_run(id) ON DELETE SET NULL;
ALTER TABLE gcp_va_observation ADD COLUMN enrichment_run_id UUID;
ALTER TABLE gcp_va_observation ADD CONSTRAINT fk_gcp_obs_enrichment_run
    FOREIGN KEY (enrichment_run_id) REFERENCES enrichment_run(id) ON DELETE SET NULL;
ALTER TABLE wiz_va_observation ADD COLUMN enrichment_run_id UUID;
ALTER TABLE wiz_va_observation ADD CONSTRAINT fk_wiz_obs_enrichment_run
    FOREIGN KEY (enrichment_run_id) REFERENCES enrichment_run(id) ON DELETE SET NULL;
ALTER TABLE appsec_findings_observation ADD COLUMN enrichment_run_id UUID;
ALTER TABLE appsec_findings_observation ADD CONSTRAINT fk_appsec_obs_enrichment_run
    FOREIGN KEY (enrichment_run_id) REFERENCES enrichment_run(id) ON DELETE SET NULL;
ALTER TABLE verizon_network_pt_observation ADD COLUMN enrichment_run_id UUID;
ALTER TABLE verizon_network_pt_observation ADD CONSTRAINT fk_vnet_obs_enrichment_run
    FOREIGN KEY (enrichment_run_id) REFERENCES enrichment_run(id) ON DELETE SET NULL;
ALTER TABLE verizon_gcp_pt_observation ADD COLUMN enrichment_run_id UUID;
ALTER TABLE verizon_gcp_pt_observation ADD CONSTRAINT fk_vgcp_obs_enrichment_run
    FOREIGN KEY (enrichment_run_id) REFERENCES enrichment_run(id) ON DELETE SET NULL;
