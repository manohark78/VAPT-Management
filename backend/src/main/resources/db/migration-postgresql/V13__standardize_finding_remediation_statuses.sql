ALTER TABLE finding_remediation_action
    DROP CONSTRAINT chk_finding_remediation_type;

UPDATE finding_remediation_action
SET action_type = 'REMEDIATED'
WHERE action_type = 'ALREADY_REMEDIATED';

ALTER TABLE finding_remediation_action
    ADD CONSTRAINT chk_finding_remediation_type CHECK (action_type IN
        ('FALSE_POSITIVE_RAISED', 'FALSE_POSITIVE_APPROVED', 'REMEDIATED', 'REMEDIATION_DATE'));
