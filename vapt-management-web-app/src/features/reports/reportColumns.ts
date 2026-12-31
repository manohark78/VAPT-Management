export const INTERNAL_COLUMNS = [
  'Display name', 'Type', 'Risk Score', 'Risk Rating', 'Compliance Status', 'Date Created (UTC)', 'Due date (UTC)', 'Targets',
  'IP Address', 'Results', 'UID', 'Asset', 'Environment', 'Tu_AppName', 'AppTags/Findings', 'OwnedBy', 'Email',
  'CM4', 'CM5', 'CM6', 'First found (UTC)', 'Last found (UTC)', 'Reintroduced date',
  'Public Facing Application', 'Application ID', 'Plan Application Owner 1', 'Plan Application Owner 2',
] as const;

export const GENERAL_COLUMNS = [
  'Display name', 'Type', 'Risk Score', 'Risk Rating', 'Compliance Status', 'Date Created (UTC)', 'Due date (UTC)', 'Targets',
  'IP Address', 'Results', 'UID', 'Environment', 'Tu_AppName', 'AppTags', 'OwnedBy', 'Email', 'CM4', 'CM5', 'CM6',
  'First found (UTC)', 'Last found (UTC)', 'Reintroduced date', 'Public Facing Application', 'Application ID',
  'Plan Application Owner 1', 'Plan Application Owner 2',
] as const;

export const APPSEC_COLUMNS = [
  'Record Id', 'Primary Owner', 'Email', 'Title', 'Severity', 'Detailed Finding Description', 'CM4', 'CM5', 'CM6',
] as const;

export function reportColumnsForSection(sectionId: string): readonly string[] {
  if (sectionId === 'appsec-findings-pt') return APPSEC_COLUMNS;
  if (sectionId === 'internal-va') return INTERNAL_COLUMNS;
  return GENERAL_COLUMNS;
}
