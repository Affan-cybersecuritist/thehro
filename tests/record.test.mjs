import test from 'node:test';
import assert from 'node:assert/strict';
import { append, verify } from '../web/js/record.js';

test('a clean record checks out, and any change is caught', async () => {
  let log = [];
  log = await append(log, { event: 'held', vpa: 'rbi.verify2291@okicici', amount: 48000, note: 'WhatsApp call' });
  log = await append(log, { event: 'released', vpa: 'rbi.verify2291@okicici', amount: 48000, note: 'code' });
  log = await append(log, { event: 'cancelled', vpa: 'x@ybl', amount: 500 });
  assert.deepEqual(await verify(log), { ok: true });
  const changed = log.map((e) => ({ ...e }));
  changed[0].amount = 4800;
  assert.deepEqual(await verify(changed), { ok: false, badAt: 0 });
  const dropped = [log[0], log[2]];
  assert.equal((await verify(dropped)).ok, false);
});
