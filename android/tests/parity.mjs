// Runs the web prototype's logic on the same inputs as Parity.java and compares.
// Usage: node tests/parity.mjs <java output json file>
import { readFileSync } from 'node:fs';
import { releaseCode } from '../../prototype/js/release.js';
import { train, predict } from '../../prototype/js/classifier.js';
import { SCAM, NORMAL } from '../../prototype/js/messages.js';
import { assess } from '../../prototype/js/risk.js';

const java = JSON.parse(readFileSync(process.argv[2], 'utf8'));
let fail = 0;
const eq = (a, b, what) => { if (JSON.stringify(a) !== JSON.stringify(b)) { fail++; console.log('DIFF', what, a, b); } };

const secret = 'q8J2m0hJ8f1yQ3c9Z0b2Lw7rT5sXkPqA4uVnE1dG';
eq(java.codes[0], await releaseCode(secret, { id: 'abc123', vpa: 'rbi.verify2291@okicici', amount: 48000 }), 'code 1');
eq(java.codes[1], await releaseCode(secret, { id: 'Zz_-09', vpa: 'armyrahul.olx@ybl', amount: 5000.5 }), 'code 2');
eq(java.codes[2], await releaseCode('AAAAAAAAAAAAAAAAAAAAAAAAAAA', { id: 'x', vpa: 'a@b', amount: 1 }), 'code 3');

const model = train(SCAM, NORMAL);
const probes = [...SCAM, ...NORMAL,
  'This is CBI officer. Your Aadhaar is linked to money laundering. Stay on video call and transfer Rs 2,00,000 for verification.',
  'Beta dinner ready hai, aa jao. Rs 200 ka doodh bhi lana.'];
probes.forEach((p, i) => {
  const js = Math.round(predict(model, p).probability * 1e6) / 1e6;
  if (Math.abs(js - java.probs[i]) > 1e-5) { fail++; console.log('DIFF prob', i, js, java.probs[i]); }
});

const now = java.now;
const hist = [['ravikirana@okaxis', 600], ['murugan.milk@oksbi', 1860], ['tneb.bill@okhdfcbank', 1240], ['priya@okaxis', 2000]].map(([vpa, amount]) => ({ vpa, name: vpa, amount }));
const ph = (kind, mins, screen, remote, msg) => ({ call: { kind, startedAt: kind === 'none' ? null : now - mins * 60000 }, screenRecorded: screen, remoteApp: remote, messageScore: msg });
const cases = [
  ['rbi.verify2291@okicici', 48000, 'pay', ph('internet', 52, false, null, 0.97)],
  ['rbi.verify2291@okicici', 75000, 'pay', ph('unknown', 40, true, 'AnyDesk', 0)],
  ['selvam.plumber@oksbi', 800, 'pay', ph('unknown', 3, false, null, 0)],
  ['ravikirana@okaxis', 450, 'pay', ph('none', 0, false, null, 0)],
  ['armyrahul.olx@ybl', 5000, 'receive', ph('unknown', 5, false, null, 0)],
  ['new.person@ybl', 12000, 'pay', ph('contact', 15, false, null, 0.7)],
];
cases.forEach(([vpa, amount, intent, phone], i) => {
  const r = assess({ vpa, amount, intent }, phone, hist, now);
  eq({ level: java.risks[i].level, score: java.risks[i].score, holdMinutes: java.risks[i].holdMinutes, n: java.risks[i].n },
     { level: r.level, score: r.score, holdMinutes: r.holdMinutes, n: r.reasons.length }, 'risk case ' + i);
});
console.log(fail ? `${fail} differences` : `parity ok: 3 release codes, ${probes.length} text scores, ${cases.length} risk cases match the web prototype`);
process.exit(fail ? 1 : 0);
