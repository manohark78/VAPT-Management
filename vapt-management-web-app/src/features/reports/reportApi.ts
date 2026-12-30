import { isReportType } from './reportTypes.ts';

/** Builds URLs only for registered report slugs, preventing cross-report path drift. */
export function reportApiPath(reportType: string, endpoint = ''): string {
  if (!isReportType(reportType)) throw new Error(`Unsupported report type: ${reportType}`);
  const suffix = endpoint ? (endpoint.startsWith('/') ? endpoint : `/${endpoint}`) : '';
  return `/api/reports/${reportType}${suffix}`;
}
