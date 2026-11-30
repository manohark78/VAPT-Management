export const REMEDIATION_ACTIONS = [
  { value: 'FALSE_POSITIVE_RAISED', label: 'False Positive Raised', adminOnly: false },
  { value: 'FALSE_POSITIVE_APPROVED', label: 'False Positive Approved', adminOnly: true },
  { value: 'REMEDIATED', label: 'Remediated', adminOnly: false },
  { value: 'REMEDIATION_DATE', label: 'Remediation Date', adminOnly: false },
] as const;

export type RemediationAction = typeof REMEDIATION_ACTIONS[number]['value'];

export function remediationActionsForRole(isAdmin: boolean) {
  return REMEDIATION_ACTIONS.filter(action => isAdmin || !action.adminOnly);
}

export function canSaveRemediation(action: string, selectedDate: string) {
  return REMEDIATION_ACTIONS.some(option => option.value === action)
    && (action !== 'REMEDIATION_DATE' || Boolean(selectedDate));
}
