import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { APPSEC_COLUMNS, GENERAL_COLUMNS, INTERNAL_COLUMNS, reportColumnsForSection } from '../src/features/reports/reportColumns.ts';

test('final output columns retain the exact approved order and counts', () => {
  assert.deepEqual(INTERNAL_COLUMNS, [
    'Display name', 'Type', 'Risk Score', 'Risk Rating', 'Compliance Status', 'Date Created (UTC)', 'Due date (UTC)', 'Targets',
    'IP Address', 'Results', 'UID', 'Asset', 'Environment', 'Tu_AppName', 'AppTags/Findings', 'OwnedBy', 'Email',
    'CM4', 'CM5', 'CM6', 'First found (UTC)', 'Last found (UTC)', 'Reintroduced date',
    'Public Facing Application', 'Application ID', 'Plan Application Owner 1', 'Plan Application Owner 2',
  ]);
  assert.deepEqual(GENERAL_COLUMNS, [
    'Display name', 'Type', 'Risk Score', 'Risk Rating', 'Compliance Status', 'Date Created (UTC)', 'Due date (UTC)', 'Targets',
    'IP Address', 'Results', 'UID', 'Environment', 'Tu_AppName', 'AppTags', 'OwnedBy', 'Email', 'CM4', 'CM5', 'CM6',
    'First found (UTC)', 'Last found (UTC)', 'Reintroduced date', 'Public Facing Application', 'Application ID',
    'Plan Application Owner 1', 'Plan Application Owner 2',
  ]);
  assert.deepEqual(APPSEC_COLUMNS, [
    'Record Id', 'Primary Owner', 'Email', 'Title', 'Severity', 'Detailed Finding Description', 'CM4', 'CM5', 'CM6',
  ]);
  assert.equal(INTERNAL_COLUMNS.length, 27);
  assert.equal(GENERAL_COLUMNS.length, 26);
  assert.equal(APPSEC_COLUMNS.length, 9);
});

test('each supported report type selects its correct column definition', () => {
  assert.equal(reportColumnsForSection('internal-va'), INTERNAL_COLUMNS);
  assert.equal(reportColumnsForSection('gcp-va'), GENERAL_COLUMNS);
  assert.equal(reportColumnsForSection('wiz-va'), GENERAL_COLUMNS);
  assert.equal(reportColumnsForSection('verizon-network-pt'), GENERAL_COLUMNS);
  assert.equal(reportColumnsForSection('verizon-gcp-pt'), GENERAL_COLUMNS);
  assert.equal(reportColumnsForSection('appsec-findings-pt'), APPSEC_COLUMNS);
});
