import { test } from 'node:test';
import assert from 'node:assert/strict';
import { assess, tickHold, holdStatus } from '../web/js/risk.js';
import { parseUpi, buildUpiLink, formatINR } from '../web/js/upi.js';
import { releaseCode, checkCode, newSecret, encodePayload, decodePayload } from '../web/js/release.js';
import { model, predict } from '../web/js/classifier.js';
import { readFileSync } from 'node:fs';

const MIN = 60000;
const now = new Date('2026-12-15T15:00:00+05:30').getTime();
const history = [
  { vpa: 'ravikirana@okaxis', name: 'Ravi Kirana', amount: 600 },
  { vpa: 'milkman@ybl', name: 'Murugan Milk', amount: 1860 },
  { vpa: 'priya@okhdfc', name: 'Priya', amount: 2000 },
];
const quiet = { call: { kind: 'none', startedAt: null }, screenRecorded: false, remoteApp: null, messageScore: 0 };

test('everyday payment to a known shop goes straight through', () => {
  const r = assess({ vpa: 'ravikirana@okaxis', amount: 600 }, quiet, history, now);
  assert.equal(r.level, 'clear');
});

test('digital arrest pattern is held, for an hour when large', () => {
  const phone = { call: { kind: 'internet', startedAt: now - 52 * MIN }, screenRecorded: false, remoteApp: null, messageScore: 0.97 };
  const r = assess({ vpa: 'rbi.verify2291@okicici', amount: 48000 }, phone, history, now);
  assert.equal(r.level, 'hold');
  assert.equal(r.holdMinutes, 30);
  const big = assess({ vpa: 'rbi.verify2291@okicici', amount: 75000 }, phone, history, now);
  assert.equal(big.holdMinutes, 60);
});

test('a call alone is context, but a first-time payee during the call is held', () => {
  const phone = { ...quiet, call: { kind: 'unknown', startedAt: now - 3 * MIN } };
  const r = assess({ vpa: 'selvamplumber@oksbi', amount: 800 }, phone, history, now);
  assert.equal(r.level, 'hold');
  assert.ok(r.reasons.some((reason) => reason.id === 'call-context'));
  const callOnly = assess({ vpa: 'ravikirana@okaxis', amount: 600 }, phone, history, now);
  assert.equal(callOnly.level, 'clear');
  assert.ok(!callOnly.reasons.some((reason) => reason.id === 'call-context'));
});

test('scanning a QR to receive money is blocked outright', () => {
  const r = assess({ vpa: 'buyer@ybl', amount: 5000, intent: 'receive' }, quiet, history, now);
  assert.equal(r.level, 'block');
});

test('hold clock waits for the call, then counts, and resets if they call back', () => {
  const onCall = { ...quiet, call: { kind: 'unknown', startedAt: now - 40 * MIN } };
  let hold = { minutes: 30, clockStartedAt: null };
  hold = tickHold(hold, onCall, now);
  assert.equal(holdStatus(hold, onCall, now).phase, 'waiting-call');
  hold = tickHold(hold, quiet, now + MIN);
  assert.equal(hold.clockStartedAt, now + MIN);
  assert.equal(holdStatus(hold, quiet, now + 11 * MIN).phase, 'countdown');
  assert.equal(Math.round(holdStatus(hold, quiet, now + 11 * MIN).remainingMs / MIN), 20);
  hold = tickHold(hold, onCall, now + 12 * MIN); // scammer calls back
  assert.equal(hold.clockStartedAt, null);
  hold = tickHold(hold, quiet, now + 20 * MIN);
  assert.equal(holdStatus(hold, quiet, now + 50 * MIN).phase, 'ready');
  assert.equal(holdStatus(hold, quiet, now + 21 * MIN, 60).phase, 'ready'); // demo speed
});

test('UPI links round-trip', () => {
  const link = buildUpiLink({ vpa: 'ravikirana@okaxis', name: 'Ravi Kirana', amount: 600, note: 'Rice' });
  assert.match(link, /^upi:\/\/pay\?pa=ravikirana%40okaxis&pn=Ravi%20Kirana&am=600.00&cu=INR/);
  const p = parseUpi(link);
  assert.equal(p.vpa, 'ravikirana@okaxis');
  assert.equal(p.amount, 600);
  assert.equal(parseUpi('https://example.com'), null);
  assert.equal(formatINR(250000), 'Rs 2,50,000');
});

test('release code matches only for the same secret and the same payment', async () => {
  const secret = newSecret();
  const req = { id: 'abc123', vpa: 'x@okicici', amount: 48000 };
  const code = await releaseCode(secret, req);
  assert.match(code, /^\d{6}$/);
  assert.equal(await checkCode(secret, req, code), true);
  assert.equal(await checkCode(newSecret(), req, code), false);
  assert.equal(await checkCode(secret, { ...req, amount: 49000 }, code), false);
  assert.deepEqual(decodePayload(encodePayload({ a: 'प्रिया', b: 1 })), { a: 'प्रिया', b: 1 });
});

test('scam text model separates held-out examples', () => {
  const scam = predict(model, 'Do not disconnect. You are under digital arrest. Transfer money to the RBI verification account now.');
  const normal = predict(model, 'Your Swiggy order is on the way and will arrive in 10 minutes.');
  const otp = predict(model, '519203 is your OTP for HDFC netbanking. Never share it with anyone.');
  assert.ok(scam.probability > 0.9, `scam ${scam.probability}`);
  assert.ok(normal.probability < 0.2, `normal ${normal.probability}`);
  assert.ok(otp.probability < 0.5, `otp ${otp.probability}`);
  assert.ok(scam.top.length > 0);
});

test('JS model matches the Python trainer on every parity example', () => {
  const lines = readFileSync(new URL('../models/scam_text_model_check.tsv', import.meta.url), 'utf8').split('\n').filter(Boolean);
  for (const line of lines) {
    const tab = line.indexOf('\t');
    assert.ok(Math.abs(predict(model, line.slice(tab + 1)).probability - Number(line.slice(0, tab))) < 1e-4, line);
  }
});

test('impersonating payee and UPI ID from a scam message match Android', async () => {
  const { assess, vpasInText } = await import('../web/js/risk.js');
  const phone = { call: { kind: 'none', startedAt: null }, screenRecorded: false, remoteApp: null,
    message: 'This is RBI officer. Send me the money to Safe.Acct@okicici now. Mail help@gmail.com', messageScore: 0.95 };
  assert.deepEqual(vpasInText(phone.message), ['safe.acct@okicici']);
  const r = assess({ vpa: 'safe.acct@okicici', name: 'RBI Verification', amount: 2000 }, phone, [], new Date('2026-12-18T12:00:00').getTime());
  assert.ok(r.reasons.some((x) => x.id === 'impersonation'));
  assert.ok(r.reasons.some((x) => x.id === 'vpa-in-message'));
  assert.equal(r.level, 'hold');
});

test('a swapped shop QR is held, the real shop is not', () => {
  const paid = [{ vpa: 'ravikirana@okaxis', name: 'Ravi Kirana', amount: 600 }];
  const calm = { call: { kind: 'none', startedAt: null }, screenRecorded: false, remoteApp: null, message: '', messageScore: 0 };
  const noon = new Date(2026, 0, 5, 12).getTime();
  assert.equal(assess({ vpa: 'quickpay8812@ybl', name: 'Ravi Kirana', amount: 600 }, calm, paid, noon).level, 'hold');
  assert.equal(assess({ vpa: 'ravikirana@okaxls', name: 'R Kirana', amount: 600 }, calm, paid, noon).level, 'hold');
  assert.equal(assess({ vpa: 'ravikirana@okaxis', name: 'Ravi Kirana', amount: 600 }, calm, paid, noon).level, 'clear');
  assert.ok(!assess({ vpa: 'meena.tailor@oksbi', name: 'Meena Tailor', amount: 600 }, calm, paid, noon).reasons.some((r) => r.id === 'qr-swap'));
});

// Same rules as Android's RiskEngine: the call that just ended, the caller's message, who the caller is, and only a call back restarting the wait.
test('a call that ended a few minutes ago still counts for a new payee', async () => {
  const { assess } = await import('../web/js/risk.js');
  const now = Date.now();
  const phone = { call: { kind: 'none', startedAt: null }, messageScore: 0, recentCall: { endedAt: now - 4 * 60000, minutes: 18, savedContact: false } };
  const r = assess({ vpa: 'newshop@okaxis', name: 'New shop', amount: 600 }, phone, [], now);
  assert.ok(r.reasons.some((x) => x.id === 'recent-call'));
  assert.equal(r.level, 'hold');
  const later = assess({ vpa: 'newshop@okaxis', name: 'New shop', amount: 600 }, { ...phone, recentCall: { ...phone.recentCall, endedAt: now - 40 * 60000 } }, [], now);
  assert.ok(!later.reasons.some((x) => x.id === 'recent-call'));
});

test('a trusted caller weighs less than a stranger, and look-alike handles are flagged', async () => {
  const { assess, isLookAlikeHandle } = await import('../web/js/risk.js');
  const now = Date.now();
  const pay = { vpa: 'newshop@okaxis', name: 'New shop', amount: 600 };
  const stranger = assess(pay, { call: { kind: 'unknown', startedAt: now, savedContact: false }, messageScore: 0 }, [], now);
  const trusted = assess(pay, { call: { kind: 'unknown', startedAt: now, trust: 'trusted', label: 'Amma' }, messageScore: 0 }, [], now);
  assert.equal(stranger.level, 'hold');
  assert.equal(trusted.level, 'check');
  assert.ok(isLookAlikeHandle('sbirefund') && !isLookAlikeHandle('oksbi') && !isLookAlikeHandle('newbankxyz'));
});

test('only a call back restarts the wait', async () => {
  const { tickHold } = await import('../web/js/risk.js');
  const now = Date.now();
  const cooling = { minutes: 30, clockStartedAt: now - 5 * 60000 };
  assert.equal(tickHold(cooling, { call: { kind: 'unknown', startedAt: now } }, now).clockStartedAt, null);
  assert.equal(tickHold(cooling, { call: { kind: 'unknown', startedAt: now, outgoing: true } }, now).clockStartedAt, cooling.clockStartedAt);
  assert.equal(tickHold(cooling, { call: { kind: 'internet', startedAt: now, trust: 'trusted' } }, now).clockStartedAt, cooling.clockStartedAt);
});

test('call story: the caller\'s message and a QR make an unknown call high risk; a saved caller stays below danger', async () => {
  const { storyRisk, storyLevel, storyActive } = await import('../web/js/risk.js');
  assert.equal(storyLevel(storyRisk({ trust: 'unknown', events: [{ kind: 'sms' }, { kind: 'qr' }, { kind: 'qr' }] })), 'danger');
  assert.ok(storyRisk({ trust: 'saved', events: [{ kind: 'sms' }, { kind: 'qr' }, { kind: 'upi' }, { kind: 'link' }] }) <= 40);
  assert.equal(storyActive({ endedAt: 0 }, 31 * 60000), false);
  assert.equal(storyActive({ endedAt: 0 }, 29 * 60000), true);
});
