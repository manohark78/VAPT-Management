ALTER TABLE enrichment_run ADD COLUMN network_version_id UUID;
ALTER TABLE enrichment_run ADD COLUMN gcp_version_id UUID;
ALTER TABLE enrichment_run ADD CONSTRAINT fk_enrichment_run_network
    FOREIGN KEY (network_version_id) REFERENCES cmdb_version(id);
ALTER TABLE enrichment_run ADD CONSTRAINT fk_enrichment_run_gcp
    FOREIGN KEY (gcp_version_id) REFERENCES cmdb_version(id);

ALTER TABLE finding_observation ADD COLUMN asset VARCHAR(120);
ALTER TABLE finding_observation ADD COLUMN public_facing_application VARCHAR(120);
