import { strict as assert } from 'node:assert';
import { createHash } from 'node:crypto';
import { test } from 'node:test';
import { digest } from '../src/digests.js';

test('digests match the ones Node makes', () => {
  assert.equal(digest('receipt'), createHash('sha256').update('receipt').digest('hex')); // AK213
});
