export type ReportTab = 'Dashboard' | 'Comments' | 'Data';

export interface ReportFilters {
  ip: string;
  application: string;
  appTag: string;
  riskRating: string;
  severity: string;
  compliance: string;
  environment: string;
  query: string;
}

export interface CommentRoute {
  ip: string | null;
  application: string | null;
  appTag: string | null;
  page: number;
}

export interface ReportRouteState {
  tab: ReportTab;
  filters: ReportFilters;
  sorting: { sort: string; direction: string };
  comments: CommentRoute;
}

function parsePage(value: string | null): number {
  const parsed = Number(value);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : 0;
}

export function parseReportRoute(params: URLSearchParams, sectionId: string, commentsEnabled: boolean): ReportRouteState {
  const matchesSection = params.get('section') === sectionId;
  const tab: ReportTab = matchesSection && params.get('tab') === 'Data' ? 'Data'
    : matchesSection && params.get('tab') === 'Comments' && commentsEnabled ? 'Comments' : 'Dashboard';
  const prefix = tab === 'Data' ? '' : 'd_';
  const filter = (key: keyof ReportFilters) => matchesSection ? params.get(`${prefix}${key}`) || '' : '';
  const filters: ReportFilters = {
    ip: filter('ip'), application: filter('application'), appTag: filter('appTag'),
    riskRating: filter('riskRating'), severity: filter('severity'), compliance: filter('compliance'),
    environment: filter('environment'), query: filter('query'),
  };
  return {
    tab,
    filters,
    sorting: {
      sort: matchesSection ? params.get(`${prefix}sort`) || 'observedAt' : 'observedAt',
      direction: matchesSection ? params.get(`${prefix}direction`) || 'desc' : 'desc',
    },
    comments: {
      ip: matchesSection && commentsEnabled ? params.get('cIp') : null,
      application: matchesSection && commentsEnabled ? params.get('cApplication') : null,
      appTag: matchesSection && commentsEnabled ? params.get('cAppTag') : null,
      page: matchesSection && commentsEnabled ? parsePage(params.get('cPage')) : 0,
    },
  };
}

export function buildReportRouteParams(
  sectionId: string,
  tab: ReportTab,
  filters: ReportFilters,
  sorting: { sort: string; direction: string },
  comments: CommentRoute,
  commentsEnabled: boolean,
): URLSearchParams {
  const params = new URLSearchParams({ section: sectionId, tab });
  const prefix = tab === 'Data' ? '' : 'd_';
  for (const [key, value] of Object.entries(filters)) {
    if (value) params.set(`${prefix}${key}`, value);
  }
  params.set(`${prefix}sort`, sorting.sort);
  params.set(`${prefix}direction`, sorting.direction);
  if (commentsEnabled) {
    if (comments.ip) params.set('cIp', comments.ip);
    if (comments.application) params.set('cApplication', comments.application);
    if (comments.appTag) params.set('cAppTag', comments.appTag);
    if (comments.page > 0) params.set('cPage', String(comments.page));
  }
  return params;
}
