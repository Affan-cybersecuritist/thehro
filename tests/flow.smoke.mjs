// Clicks through the main demo flows in a simulated browser (jsdom).
// Run: NODE_PATH=<dir with jsdom> node tests/flow.smoke.mjs
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
const require = createRequire(process.env.JSDOM_FROM || import.meta.url);
const { JSDOM } = require('jsdom');
const here = path.dirname(fileURLToPath(import.meta.url));
const html = readFileSync(path.join(here, '..', 'index.html'), 'utf8');
const dom = new JSDOM(html, { url: 'https://thehro.example/', pretendToBeVisual: true });
const w = dom.window;
for (const k of ['window', 'document', 'location', 'localStorage', 'history', 'HTMLElement', 'Event']) globalThis[k] = k === 'window' ? w : w[k];
Object.defineProperty(globalThis, 'navigator', { value: w.navigator, configurable: true });
w.scrollTo = () => {};
w.open = (u) => { globalThis.lastOpened = u; };

await import('../js/app.js');
const $ = (s) => w.document.querySelector(s);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const click = (s) => { const el = typeof s === 'string' ? $(s) : s; if (!el) throw new Error('missing ' + s); el.click(); };
const submit = (s) => $(s).dispatchEvent(new w.Event('submit', { bubbles: true, cancelable: true }));
const text = () => $('#phone').textContent.replace(/\s+/g, ' ');
const expect = (cond, msg) => { if (!cond) { console.log('FAIL:', msg, '\n', text().slice(0, 400)); process.exit(1); } console.log('ok -', msg); };

// 0. Demo sign-in with the test number and code
expect(/Sign in with your mobile number/.test(text()), 'sign-in screen comes first');
$('#login-phone').value = '91234 56789'; submit('#login-form');
expect(!$('#login-error').hidden, 'a number other than the test number is refused');
$('#login-phone').value = '98765 43210'; submit('#login-form');
$('#otp').value = '111111'; submit('#otp-form');
expect(!$('#otp-error').hidden, 'a wrong code is refused');
$('#otp').value = '123456'; submit('#otp-form');
expect(/Namaste/.test(text()), 'signed in with the test number');

// 1. Digital arrest story: WhatsApp call 52 min, scam message, RBI QR for 48,000
click('[data-preset="arrest"]');
expect(/experimental signal|No familiar scam-script wording matched/.test($('#model-out').textContent), 'local text model reports wording evidence without claiming a calibrated probability');
click('[data-action="scan"]');
click('[data-action="sample"][data-i="1"]');
expect(/paying or receiving/.test(text()), 'unknown payee asks paying or receiving');
click('[data-action="intent"][data-intent="pay"]');
expect($('#amt').value === '48000', 'amount filled from the QR');
submit('#amount-form');
expect($('.screen.hold'), 'payment is held');
expect(/wait starts when you hang up/.test(text()), 'clock waits for the call to end');
expect(/no earlier Thehro handoff/.test(text()) && /active call overlaps with another payment warning/.test(text()), 'shared message, QR payee, and call context appear in the same hold reasons');

// 2. Hang up: countdown starts
w.document.querySelector('input[name="call"][value="none"]').click();
w.document.querySelector('input[name="call"][value="none"]').dispatchEvent(new w.Event('change', { bubbles: true }));
await sleep(1200);
expect(/If they call again, the wait starts over/.test(text()), 'countdown runs after hang-up');

// 3. Scammer calls back: clock resets
const unk = w.document.querySelector('input[name="call"][value="unknown"]');
unk.checked = true; unk.dispatchEvent(new w.Event('change', { bubbles: true }));
await sleep(1200);
expect(/wait starts when you hang up/.test(text()), 'call-back pauses and resets the clock');

// 4. Trusted person releases with a code
click('[data-action="helper-demo"]');
expect(/stopped a payment/.test(text()), 'helper view shows the summary');
const spoke = $('#spoke'); spoke.checked = true; spoke.dispatchEvent(new w.Event('change'));
click('#show-code');
await sleep(200);
const code = $('.release-code').textContent.replace(/\D/g, '');
expect(/^\d{6}$/.test(code), 'helper phone makes a 6-digit code');
click('[data-action="open-hold"]');
$('#code').value = '000000'; submit('#code-form'); await sleep(200);
expect(/does not match/.test(text()) || code === '000000', 'wrong code is refused');
$('#code').value = code; submit('#code-form'); await sleep(200);
expect(/Ready to pay/.test(text()) && /released this payment/.test(text()), 'right code releases the payment');
expect(/upi:\/\/pay\?pa=rbi.verify2291%40okicici/.test($('a.btn.go').getAttribute('href')), 'UPI link is built for the hand-off');

// 5. OLX "scan to receive"
click('[data-preset="olx"]');
click('[data-action="scan"]'); click('[data-action="sample"][data-i="2"]');
click('[data-action="intent"][data-intent="receive"]');
expect($('.screen.block') && /takes money from you/.test(text()), 'scan-to-receive is blocked');
click('[data-action="cancel"]');
expect(/1930/.test(text()), 'cancel screen gives the 1930 helpline');

// 6. Everyday payment to the usual shop
click('[data-preset="quiet"]');
click('[data-action="pay-known"][data-vpa="ravikirana@okaxis"]');
$('#amt').value = '450'; submit('#amount-form');
expect(/Ready to pay/.test(text()) && /Nothing on your phone/.test(text()), 'known shop goes straight to the UPI app');

// 7. New recipient plus an active call crosses the shared hold threshold.
click('[data-preset="plumber"]');
click('[data-action="manual"]');
$('#vpa').value = 'selvam.plumber@oksbi'; submit('#manual-form');
$('#amt').value = '800'; submit('#amount-form');
expect($('.screen.hold') && /active call overlaps with another payment warning/.test(text()), 'new payee plus active call enters hold with an explicit context reason');

// 6. Tamper-proof record has the holds, releases and cancels, and checks out
click('[data-nav="home"]');
click('[data-action="record"]');
expect(/Tamper-proof record/.test(text()) && $('.rec-list'), 'record screen lists events');
click('[data-action="verify-record"]'); await sleep(200);
expect(/entries match/.test(text()), 'record checks out');
click('[data-action="tamper-record"]'); await sleep(200);
expect(/breaks the check at entry 1/.test(text()), 'an edited copy is caught');

console.log('all flows passed');
process.exit(0);
