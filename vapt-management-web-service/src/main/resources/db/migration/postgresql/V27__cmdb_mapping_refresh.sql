-- Staged mappings are never joined into normal finding reads. Commit all sections together.
CREATE TABLE cmdb_refresh (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 revision integer NOT NULL DEFAULT 1,
 status text NOT NULL CHECK (status IN ('QUEUED','RUNNING','COMPLETED','FAILED','UNDO_QUEUED','UNDO_RUNNING','ROLLED_BACK')),
 actor text NOT NULL, undo_actor text,
 previous_versions jsonb NOT NULL, target_versions jsonb NOT NULL,
 pinned_versions jsonb, reports jsonb NOT NULL DEFAULT '{}',
 current_section text, processed bigint NOT NULL DEFAULT 0, total bigint NOT NULL DEFAULT 0,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(), finished_at timestamptz, reversed_at timestamptz,
 message text
);
CREATE TABLE cmdb_mapping_delta (
 job_id bigint NOT NULL REFERENCES cmdb_refresh(id), section text NOT NULL, finding_id uuid NOT NULL,
 before_values jsonb NOT NULL, after_values jsonb NOT NULL, PRIMARY KEY(job_id,section,finding_id)
);

CREATE INDEX cmdb_mapping_finding ON cmdb_mapping_delta(section,finding_id);
-- Reconstruct both sides of a rollback without treating either action as a report upload.
CREATE VIEW cmdb_mapping_change AS
 SELECT d.section,d.finding_id,e.changed_at,v.key AS field_name,v.value AS old_value
 FROM cmdb_mapping_delta d JOIN cmdb_refresh j ON j.id=d.job_id
 CROSS JOIN LATERAL (VALUES(j.finished_at,d.before_values),(j.reversed_at,d.after_values)) e(changed_at,fields)
 CROSS JOIN LATERAL jsonb_each_text(e.fields) v
 WHERE e.changed_at IS NOT NULL AND d.before_values->v.key IS DISTINCT FROM d.after_values->v.key;
