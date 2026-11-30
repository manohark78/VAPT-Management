import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { buildReportRouteParams, parseReportRoute } from '../src/features/reports/reportRouteState.ts';
import type { ReportFilters, ReportTab } from '../src/features/reports/reportRouteState.ts';

const section = 'WIZ';
const filters: ReportFilters = {
  ip: '10.0.0.7', application: 'Portal', appTag: 'Widget', riskRating: 'High',
  severity: '', compliance: '', environment: 'Prod', query: '',
};
const sorting = { sort: 'observedAt', direction: 'desc' };

function url(tab: ReportTab, comments: { ip: string | null; application: string | null; appTag: string | null; page: number }, currentFilters = filters): URLSearchParams {
  return buildReportRouteParams(section, tab, currentFilters, sorting, comments, true);
}

test('Comments defaults to the IP list and restores each selected hierarchy level', () => {
  const initial = parseReportRoute(new URLSearchParams('section=WIZ&tab=Comments'), section, true);
  assert.equal(initial.tab, 'Comments');
  assert.deepEqual(initial.comments, { ip: null, application: null, appTag: null, page: 0 });

  const ip = url('Comments', { ip: '10.0.0.7', application: null, appTag: null, page: 0 });
  assert.deepEqual(parseReportRoute(ip, section, true).comments,
    { ip: '10.0.0.7', application: null, appTag: null, page: 0 });

  const application = url('Comments', { ip: '10.0.0.7', application: 'Portal', appTag: null, page: 0 });
  assert.deepEqual(parseReportRoute(application, section, true).comments,
    { ip: '10.0.0.7', application: 'Portal', appTag: null, page: 0 });

  const appTag = url('Comments', { ip: '10.0.0.7', application: 'Portal', appTag: 'Widget', page: 2 });
  assert.deepEqual(parseReportRoute(appTag, section, true).comments,
    { ip: '10.0.0.7', application: 'Portal', appTag: 'Widget', page: 2 });
});

test('refresh and history navigation restore Comments and Data state without mixing filters', () => {
  const comments = url('Comments', { ip: '10.0.0.7', application: 'Portal', appTag: null, page: 1 });
  const data = url('Data', { ip: '10.0.0.7', application: 'Portal', appTag: null, page: 1 });

  assert.equal(data.get('ip'), '10.0.0.7');
  assert.equal(data.get('d_ip'), null);
  assert.equal(data.get('cApplication'), 'Portal');
  assert.equal(comments.get('d_ip'), '10.0.0.7');
  assert.equal(comments.get('ip'), null);
  assert.equal(comments.get('cPage'), '1');

  const restoredData = parseReportRoute(new URLSearchParams(data), section, true);
  assert.equal(restoredData.tab, 'Data');
  assert.equal(restoredData.filters.ip, '10.0.0.7');
  assert.equal(restoredData.comments.application, 'Portal');

  const restoredComments = parseReportRoute(new URLSearchParams(comments), section, true);
  assert.equal(restoredComments.tab, 'Comments');
  assert.equal(restoredComments.filters.ip, '10.0.0.7');
  assert.equal(restoredComments.comments.application, 'Portal');
  assert.equal(restoredComments.comments.page, 1);
});

test('route parser rejects stale section context and disables AppSec Comments', () => {
  const otherSection = parseReportRoute(new URLSearchParams('section=OTHER&tab=Comments&cIp=10.0.0.7'), section, true);
  assert.equal(otherSection.tab, 'Dashboard');
  assert.equal(otherSection.comments.ip, null);
  assert.equal(otherSection.filters.ip, '');

  const switchedSection = parseReportRoute(
    new URLSearchParams('section=INTERNAL_VA_BRINQA&tab=Comments&cIp=10.0.0.7&cApplication=Portal&cAppTag=Widget'),
    'INTERNAL_VA_BRINQA', true,
  );
  assert.deepEqual(switchedSection.comments, { ip: '10.0.0.7', application: 'Portal', appTag: 'Widget', page: 0 });
  const cleanSection = parseReportRoute(new URLSearchParams('section=INTERNAL_VA_BRINQA&tab=Dashboard'), 'INTERNAL_VA_BRINQA', true);
  assert.deepEqual(cleanSection.comments, { ip: null, application: null, appTag: null, page: 0 });

  const appSec = parseReportRoute(new URLSearchParams('section=APPSEC_FINDINGS_PT&tab=Comments&cIp=10.0.0.7'), 'APPSEC_FINDINGS_PT', false);
  assert.equal(appSec.tab, 'Dashboard');
  assert.equal(appSec.comments.ip, null);
});
