import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { reportApiPath } from '../src/features/reports/reportApi.ts';
import { REPORT_SECTIONS, VA_REPORT_IDS } from '../src/features/reports/reportTypes.ts';

test('registered report slugs map to the canonical per-report backend routes', () => {
  assert.deepEqual(REPORT_SECTIONS.map(({ id }) => id), [
    'internal-va', 'gcp-va', 'wiz-va', 'verizon-network-pt', 'verizon-gcp-pt', 'appsec-findings-pt',
  ]);
  for (const { id } of REPORT_SECTIONS) {
    assert.equal(reportApiPath(id, 'data'), `/api/reports/${id}/data`);
    assert.equal(reportApiPath(id, '/dashboard/reconciliation'), `/api/reports/${id}/dashboard/reconciliation`);
    assert.equal(reportApiPath(id, 'exports/xlsx'), `/api/reports/${id}/exports/xlsx`);
  }
  assert.equal(VA_REPORT_IDS.length, 5);
});

test('unregistered and legacy report identifiers cannot form API routes', () => {
  assert.throws(() => reportApiPath('legacy-report', 'data'), /Unsupported report type/);
  assert.throws(() => reportApiPath('anything', 'data'), /Unsupported report type/);
});
