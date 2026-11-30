-- The remediation owner is business data, separate from the authenticated audit actor.
ALTER TABLE finding_remediation_action ADD COLUMN remediation_owner VARCHAR(255);
