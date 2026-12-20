// Clicks through the main demo flows in a simulated browser (jsdom).
// Run: NODE_PATH=<dir with jsdom> node tests/flow.smoke.mjs
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
const require = createRequire(process.env.JSDOM_FROM || import.meta.url);
const { JSDOM } = require('jsdom');
const here = path.dirname(fileURLToPath(import.meta.url));
const html = readFileSync(path.join(here, '..', 'web', 'index.html'), 'utf8');
const dom = new JSDOM(html, { url: 'https://thehro.example/', pretendToBeVisual: true });
const w = dom.window;
for (const k of ['window', 'document', 'location', 'localStorage', 'history', 'HTMLElement', 'Event']) globalThis[k] = k === 'window' ? w : w[k];
Object.defineProperty(globalThis, 'navigator', { value: w.navigator, configurable: true });
w.scrollTo = () => {};
w.open = (u) => { globalThis.lastOpened = u; };

await import('../web/js/app.js');
const $ = (s) => w.document.querySelector(s);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const click = (s) => { const el = typeof s === 'string' ? $(s) : s; if (!el) throw new Error('missing ' + s); el.click(); };
const submit = (s) => $(s).dispatchEvent(new w.Event('submit', { bubbles: true, cancelable: true }));
const text = () => $('#phone').textContent.replace(/\s+/g, ' ');
const expect = (cond, msg) => { if (!cond) { console.log('FAIL:', msg, '\n', text().slice(0, 400)); process.exit(1); } console.log('ok -', msg); };

// 0. Choose a mode directly; no fake login or OTP is presented.
expect(/Start the guided demo/.test(text()) && /Pay from this browser/.test(text()), 'mode chooser is the first screen');
expect($('.path-help') && /Scan a payment QR/.test($('.path-help').textContent) && /browser cannot see calls or messages/.test($('.path-help').textContent), 'startup quick guide explains the browser and Android boundaries');
expect($('#app').dataset.screen === 'login' && /\.app\[data-screen="login"\] \.app-nav \{ visibility: hidden; \}/.test(readFileSync(path.join(here, '..', 'web', 'css', 'app.css'), 'utf8')), 'the menu is hidden on the start screen, where it would do nothing');
const savedBeforeDemo = localStorage.getItem('thehro-v1');
click('[data-action="enter-demo"]');
expect($('#tour') && /Meet Kamala/.test($('#tour').textContent) && $('#tour.centered'), 'guided demo opens straight into the story tour');
click('[data-tour="next"]');
expect(/Thehro sees the call/.test($('#tour').textContent) && $('#watch.warn'), 'tour step 2 lights up the call card, with the WhatsApp call on');
click('[data-tour="next"]');
expect($('#situation').classList.contains('open') && /He sent her this message/.test($('#tour').textContent), 'tour opens the demo panel for the scam message');
click('[data-tour="back"]'); click('[data-tour="skip"]');
expect(!$('#tour'), 'Skip ends the tour');
click('[data-preset="olx"]');
expect(/selling a sofa/.test($('#tour').textContent) && $('input[name="call"]:checked').value === 'none' && /OLX/.test($('#message').value) && $('[data-preset="olx"]').getAttribute('aria-pressed') === 'true' && $('[data-preset="arrest"]').getAttribute('aria-pressed') === 'false', 'picking another story resets the call, message and tour to that story');
click('[data-action="lang"][data-lang="hi"]');
expect($('#call-kind span').textContent === 'कॉल नहीं (फ़ोन रखें)' && /कहानी/.test($('#situation legend').textContent) && /कमला|डेमो/.test($('#tour').textContent), 'demo panel and tour switch to Hindi');
click('[data-action="lang"][data-lang="en"]');
click('[data-preset="arrest"]');
for (let i = 0; i < 11; i++) click('[data-tour="next"]');
await sleep(1200);
expect(/calls back/.test($('#tour').textContent) && $('input[name="call"]:checked').value === 'none' && $('.screen.hold.phase-countdown'), 'tour reaches the call-back step with the clock running');
click('[data-tour="next"]');
await sleep(1200);
expect($('input[name="call"]:checked').value === 'internet' && $('.screen.hold.phase-waiting-call'), 'the call-back puts the hold back to waiting for the call');
for (let i = 0; i < 4; i++) click('[data-tour="next"]');
expect($('.tour-novel li') && $('.tour-novel').children.length === 3, 'tour ends with the three reasons Thehro is new');
click('[data-preset="arrest"]'); click('[data-tour="skip"]');
expect(/Namaste/.test(text()) && /DEMO · SIMULATED/.test(text()), 'guided demo opens the same app screens without login');
expect(!/ravikirana@okaxis/i.test(text()), 'demo does not reveal saved recipient history');
click('[data-action="scan"]'); click('[data-action="sample"][data-i="1"]');
click('[data-action="intent"][data-intent="pay"]'); submit('#amount-form');
expect($('.screen.hold') && /DEMO · SIMULATED/.test(text()), 'sample payment uses the same hold screen and is clearly simulated');
click('[data-action="ask-helper"]');
expect(/DEMO · SIMULATED/.test(text()) && /simulated in this browser/.test(text()), 'Ask Priya in demo stays local to the browser');
$('#spoke').click(); $('#show-code').click();
await sleep(200);
const demoCode = $('#code-slot .release-code').textContent.replace(/\s/g, '');
click('[data-action="open-hold"]'); $('#code').value = demoCode; submit('#code-form'); await sleep(200);
expect(/Demo complete/.test(text()) && !$('a[data-action="opened-upi"]'), 'Priya demo release never offers a real UPI handoff');
expect(localStorage.getItem('thehro-v1') === savedBeforeDemo, 'demo data does not change saved browser state');
click('[data-action="exit-demo"]');
expect(/Start the guided demo/.test(text()), 'exit demo returns to the mode chooser');
expect(localStorage.getItem('thehro-v1') === savedBeforeDemo, 'exit demo restores the prior browser state');
click('[data-action="enter-browser"]');
expect(/BROWSER PAYMENT FLOW/.test(text()), 'browser payment path states cellular-call limitation');

// 1. Digital arrest story: WhatsApp call 52 min, scam message, RBI QR for 48,000
click('[data-preset="arrest"]');
expect(/second opinion, not proof|No familiar scam-script wording matched/.test($('#model-out').textContent), 'local text model reports wording evidence without claiming a calibrated probability');
click('[data-action="scan"]');
click('[data-action="sample"][data-i="1"]');
expect(/paying or receiving/.test(text()), 'unknown payee asks paying or receiving');
click('[data-action="intent"][data-intent="pay"]');
expect($('#amt').value === '48000', 'amount filled from the QR');
submit('#amount-form');
expect($('.screen.hold'), 'payment is held');
expect(/wait starts when you hang up/.test(text()), 'clock waits for the call to end');
expect(/haven't paid this UPI ID through Thehro before/.test(text()) && /on a call while paying someone with warning signs/.test(text()), 'shared message, QR payee, and call context appear in the same hold reasons');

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
expect(/upi:\/\/pay\?pa=rbi.verify2291%40okicici/.test($('a[data-action="opened-upi"]').getAttribute('href')), 'UPI link is built for the hand-off');
expect($('.handoff img') && /Continue on your phone/.test(text()), 'a computer offers to finish the payment on the phone');

// 5. OLX "scan to receive"
click('[data-preset="olx"]');
click('[data-action="scan"]'); click('[data-action="sample"][data-i="2"]');
click('[data-action="intent"][data-intent="receive"]');
expect($('.screen.block') && /takes money from you/.test(text()), 'scan-to-receive is blocked');
click('[data-action="cancel"]');
expect(/1930/.test(text()), 'cancel screen gives the 1930 helpline');

// 6. Everyday payment to the usual shop
click('[data-preset="quiet"]');
// A real browser starts with no payees: pay the shop once, then it is a known shop.
click('[data-nav="home"]'); click('[data-action="manual"]');
$('#vpa').value = 'ravikirana@okaxis'; submit('#manual-form');
$('#amt').value = '600'; submit('#amount-form');
expect(/haven't paid this UPI ID through Thehro before/.test(text()), 'first payment to a new shop asks for a look first');
await sleep(5200); click('#pay-anyway');
$('[data-action="opened-upi"]').addEventListener('click', (e) => e.preventDefault()); click('[data-action="opened-upi"]'); await sleep(500);
click('[data-action="paid-yes"]');
click('[data-action="pay-known"][data-vpa="ravikirana@okaxis"]');
$('#amt').value = '450'; submit('#amount-form');
expect(/Ready to pay/.test(text()) && /Nothing on your phone/.test(text()), 'known shop goes straight to the UPI app');

// 7. New recipient plus an active call crosses the shared hold threshold.
click('[data-preset="plumber"]');
click('[data-action="manual"]');
$('#vpa').value = 'selvam.plumber@oksbi'; submit('#manual-form');
$('#amt').value = '800'; submit('#amount-form');
expect($('.screen.hold') && /on a call while paying someone with warning signs/.test(text()), 'new payee plus active call enters hold with an explicit context reason');

// 5c. The scammer hangs up first and the payment comes after: the call that just ended still counts
click('[data-action="cancel"]');
click('[data-preset="quiet"]');
click('[data-action="upi-open"]');
expect(/opened normally/.test($('#caption').textContent) && !$('.screen.block'), 'with no call, opening PhonePe is left alone');
const ring = w.document.querySelector('input[name="call"][value="unknown"]');
ring.checked = true; ring.dispatchEvent(new w.Event('change', { bubbles: true }));
click('[data-action="upi-open"]');
expect(/You are on a call with an unknown number/.test(text()) && /Scan their QR with Thehro first/.test(text()), 'opening PhonePe during an unknown call shows the stop screen');
click('[data-nav="home"]');
const hang = w.document.querySelector('input[name="call"][value="none"]');
hang.checked = true; hang.dispatchEvent(new w.Event('change', { bubbles: true }));
click('[data-action="upi-open"]');
expect(/An unknown number just called you/.test(text()), 'opening PhonePe right after the unknown call still shows the stop screen');
click('[data-nav="home"]');
expect(/This call so far/.test(text()) && /PhonePe opened/.test(text()) && /High risk|Be careful/.test(text()), 'Home shows the call story with the UPI app linked to it');
click('[data-nav="home"]');
click('[data-action="manual"]');
$('#vpa').value = 'sbi.kyc.refund@sbirefund'; submit('#manual-form');
$('#amt').value = '2500'; submit('#amount-form');
expect(/called you just now/.test(text()) && /looks made up to sound like a bank/.test(text()) && $('.screen.hold'),
  'after hang-up, a new look-alike payee is still held because the call just ended');

// 6. Payment history has the holds, releases and cancels, and checks out
click('[data-nav="home"]');
click('[data-action="record"]');
expect(/Payment history/.test(text()) && $('.rec-list'), 'record screen lists events');
click('[data-action="verify-record"]'); await sleep(200);
expect(/entries match/.test(text()), 'record checks out');
click('[data-action="tamper-record"]'); await sleep(200);
expect(/breaks the check at entry 1/.test(text()), 'an edited copy is caught');

// 7. A real browser payment with no call: real-time wait, and the screen does not talk about a call that never happened
click('[data-nav="home"]');
click('[data-preset="quiet"]');
click('[data-action="manual"]');
$('#vpa').value = 'rbi.refund22@okicici'; submit('#manual-form');
$('#amt').value = '25000'; submit('#amount-form');
await sleep(300);
expect($('.screen.hold') && /Take a few minutes before you pay/.test(text()) && !/The call has ended/.test(text()) && !/Demo speed/.test(text()) && /When the wait ends/.test(text()) && !/If they call again/.test(text()),
  'browser mode holds in real time and does not say a call ended when there was none');

// 8. Home counts each payment once: a hold and its cancel are one payment
click('[data-action="cancel"]');
click('[data-action="home"]');
{
  const ledger = JSON.parse(localStorage.getItem('thehro-v1')).ledger;
  const today = ledger.filter((e) => new Date(e.at).toDateString() === new Date().toDateString());
  const once = today.filter((e) => e.event === 'held' || e.event === 'blocked' || (e.event === 'released' && e.note === 'after the check')).length;
  const shown = Number($('.stats div b').textContent);
  expect(shown === once && shown < today.length, `Home counts ${shown} payments for ${today.length} history entries`);
}

// 9. Signing out of the browser flow returns to the start screen without the browser banner
click('[data-nav="settings"]');
click('[data-action="sign-out"]');
expect(/Start the guided demo/.test(text()) && !/BROWSER PAYMENT FLOW/.test(text()), 'after signing out, the start screen has no browser-flow banner');

console.log('all flows passed');
process.exit(0);
