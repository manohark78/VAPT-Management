import {strict as assert} from 'node:assert';
import {test} from 'node:test';
import {snapshotDates} from '../src/features/reports/snapshotDates.ts';

test('future dates are disabled using India midnight, even outside India',()=>{
  const before=new Date('2026-12-31T18:29:59Z');
  assert.equal(snapshotDates('','2027-01-01',before).invalid,true);
  assert.equal(snapshotDates('','2027-01-01',new Date('2026-12-31T18:30:00Z')).invalid,false);
  assert.equal(snapshotDates('2026-12-31','',before).invalid,true);
});
test('baseline precedes the selected IST day including leap day',()=>{
  const limits=snapshotDates('2024-02-29','2024-03-01',new Date('2024-03-02T08:00:00Z'));
  assert.equal(limits.latestBaseline,'2024-02-29');
  assert.equal(limits.invalid,false);
  assert.equal(snapshotDates('2024-03-01','2024-03-01').invalid,true);
});
