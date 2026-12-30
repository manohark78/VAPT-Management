export interface ReportSection {
  id: string;
  name: string;
}

/** Canonical public route slugs accepted by the ReportType registry. */
export const REPORT_SECTIONS: readonly ReportSection[] = [
  { id: 'internal-va', name: 'Internal VA Findings' },
  { id: 'gcp-va', name: 'GCP VA Findings' },
  { id: 'wiz-va', name: 'Wiz VA Findings' },
  { id: 'verizon-network-pt', name: 'Verizon Network PT Findings' },
  { id: 'verizon-gcp-pt', name: 'Verizon GCP PT Findings' },
  { id: 'appsec-findings-pt', name: 'AppSec PT Findings' },
];

export const VA_REPORT_IDS = REPORT_SECTIONS.filter(section => section.id !== 'appsec-findings-pt').map(section => section.id);
export const APPSEC_REPORT_ID = 'appsec-findings-pt';

export function isReportType(value: string | null | undefined): value is string {
  return REPORT_SECTIONS.some(section => section.id === value);
}
