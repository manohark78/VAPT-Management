import test from 'node:test';
import assert from 'node:assert/strict';
import { canSaveRemediation, remediationActionsForRole } from '../src/features/reports/remediationActions.ts';

test('remediation picker exposes the four actions and only admins see approval', () => {
  assert.deepEqual(remediationActionsForRole(false).map(action => action.value), [
    'FALSE_POSITIVE_RAISED', 'REMEDIATED', 'REMEDIATION_DATE',
  ]);
  assert.deepEqual(remediationActionsForRole(true).map(action => action.value), [
    'FALSE_POSITIVE_RAISED', 'FALSE_POSITIVE_APPROVED', 'REMEDIATED', 'REMEDIATION_DATE',
  ]);
});

test('only remediation date requires a selected date and only known actions can save', () => {
  assert.equal(canSaveRemediation('FALSE_POSITIVE_RAISED', ''), true);
  assert.equal(canSaveRemediation('REMEDIATED', ''), true);
  assert.equal(canSaveRemediation('REMEDIATION_DATE', ''), false);
  assert.equal(canSaveRemediation('REMEDIATION_DATE', '2026-11-29', new Date('2026-11-29T18:29Z')), true);
  assert.equal(canSaveRemediation('REMEDIATION_DATE', '2026-11-29', new Date('2026-11-29T18:30Z')), false);
  assert.equal(canSaveRemediation('UNKNOWN', '2026-11-29'), false);
});
