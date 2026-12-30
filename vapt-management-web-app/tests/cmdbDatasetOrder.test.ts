import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { CMDB_DATASET_ORDER } from '../src/features/cmdb/cmdbDatasetOrder.ts';

test('CMDB has exactly the five canonical dataset cards in backend order', () => {
  assert.deepEqual(CMDB_DATASET_ORDER, ['SERVER', 'NETWORK', 'GCP', 'APPLICATION_INVENTORY', 'OWNER_EMAIL_MAPPING']);
  assert.equal(CMDB_DATASET_ORDER.length, 5);
});
