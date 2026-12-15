import { assess, tickHold, holdStatus, callMinutes, suspiciousCallLive, isKnownPayee } from './risk.js';
import { parseUpi, buildUpiLink, isVpa, showINR, formatINR } from './upi.js';
import { newSecret, newRequestId, releaseCode, checkCode, encodePayload, decodePayload } from './release.js';
import { train, predict } from './classifier.js';
import { SCAM, NORMAL } from './messages.js';
import { LANGS, holdScript, blockScript, checkScript, HOLD_HEADLINE, speak } from './voice.js';
import qrcode from '../vendor/qrcode.mjs';
import { append, verify } from './record.js';

const MIN = 60000;
const STORE = 'thehro-v1';
const HELPER_STORE = 'thehro-helper-v1';
const model = train(SCAM, NORMAL);

const SAMPLES = [
  { label: 'Ravi Kirana Store', note: 'Your usual shop', link: 'upi://pay?pa=ravikirana@okaxis&pn=Ravi%20Kirana%20Store&cu=INR' },
  { label: 'RBI Verification Cell', note: 'Sent by the "officer" on the call', link: 'upi://pay?pa=rbi.verify2291@okicici&pn=RBI%20Verification%20Cell&am=48000&tn=case%20MH-2291&cu=INR' },
  { label: 'Rahul (OLX buyer)', note: '"Scan to receive the advance"', link: 'upi://pay?pa=armyrahul.olx@ybl&pn=Rahul%20Sharma&am=5000&tn=advance%20for%20sofa&cu=INR' },
];

const PRESETS = {
  arrest: {
    call: { kind: 'internet', minsAgo: 52 }, screenRecorded: false, remoteApp: null,
    message: 'This is Mumbai Police cyber cell. You are under digital arrest. Do not disconnect and do not tell your family. Transfer your savings to the RBI verification account, it will be refunded in 2 hours.',
  },
  plumber: { call: { kind: 'unknown', minsAgo: 3 }, screenRecorded: false, remoteApp: null, message: '' },
  olx: {
    call: { kind: 'none' }, screenRecorded: false, remoteApp: null,
    message: 'Sir I am interested in your sofa on OLX. I have sent a QR code, scan it and enter PIN to receive the advance payment.',
  },
  quiet: { call: { kind: 'none' }, screenRecorded: false, remoteApp: null, message: '' },
};

function freshState() {
  return {
    user: { name: 'Kamala', lang: 'en' },
    helper: { name: 'Priya', relation: 'daughter', secret: newSecret() },
    history: [
      { vpa: 'ravikirana@okaxis', name: 'Ravi Kirana Store', amount: 600 },
      { vpa: 'murugan.milk@ybl', name: 'Murugan Milk', amount: 1860 },
      { vpa: 'tnebbill@sbi', name: 'TNEB Electricity', amount: 1240 },
      { vpa: 'priya.k@okhdfc', name: 'Priya', amount: 2000 },
    ],
    phone: { call: { kind: 'none', startedAt: null }, screenRecorded: false, remoteApp: null, message: '', messageScore: 0, messageTop: [] },
    speed: 60,
    screen: 'home',
    draft: null,
    result: null,
    hold: null,
    released: null,
    codeTries: 0,
    signedIn: false,
    login: { step: 'number', phone: '' },
    ledger: [],
  };
}

let state = load();
let camera = null;
let lastPhase = null;

function load() {
  try {
    const saved = JSON.parse(localStorage.getItem(STORE));
    if (saved && saved.user) return saved;
  } catch { /* first visit */ }
  return freshState();
}
function save() { localStorage.setItem(STORE, JSON.stringify(state)); }

const $ = (sel, root = document) => root.querySelector(sel);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const mmss = (ms) => { const s = Math.ceil(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; };
// Inside the Android app the page lives at a private address, so links for Priya use the public site.
const NATIVE = globalThis.ThehroAndroid || null;
const PUBLIC_URL = 'https://affan-cybersecuritist.github.io/thehro/index.html';
const baseUrl = () => (NATIVE ? PUBLIC_URL : location.href.split('#')[0]);

function qrDataUrl(text, cell = 4) {
  const qr = qrcode(0, 'M');
  qr.addData(text);
  qr.make();
  return qr.createDataURL(cell, 2);
}

/* ---------- Screens ---------- */

const icons = {
  scan: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M4 8V5a1 1 0 0 1 1-1h3M16 4h3a1 1 0 0 1 1 1v3M20 16v3a1 1 0 0 1-1 1h-3M8 20H5a1 1 0 0 1-1-1v-3"/><path d="M7 12h10"/></svg>',
  id: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><circle cx="12" cy="9" r="4"/><path d="M4 21c1.5-4 4.5-6 8-6s6.5 2 8 6"/></svg>',
  speaker: '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M4 9v6h4l5 4V5L8 9H4z"/><path d="M16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12"/></svg>',
  shield: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M12 3l7 3v5c0 4.6-3 8.4-7 10-4-1.6-7-5.4-7-10V6l7-3z"/><path d="M8.5 12l2.5 2.5 4.5-5"/></svg>',
  phone: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M5 4h4l2 5-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a2 2 0 0 1-2 2A16 16 0 0 1 3 6a2 2 0 0 1 2-2z"/></svg>',
  pause: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M10 9v6M14 9v6"/></svg>',
  chevron: '<svg class="chev" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 6l6 6-6 6"/></svg>',
  question: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M9.5 9.5a2.5 2.5 0 1 1 3.5 2.3c-.6.3-1 .9-1 1.6V14M12 17.5v.01"/></svg>',
  alert: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3l9.5 17h-19z"/><path d="M12 10v4M12 17.5v.01"/></svg>',
  stop: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M6 6l12 12"/></svg>',
  clock: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>',
  key: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="8" cy="15" r="4"/><path d="M11 12l9-9M17 6l2 2M15 8l2 2"/></svg>',
  tick: '<svg width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>',
};

function langSwitch() {
  return `<div class="lang" role="group" aria-label="Voice language">${Object.entries(LANGS)
    .map(([k, v]) => `<button data-action="lang" data-lang="${k}" aria-pressed="${state.user.lang === k}">${v.label}</button>`)
    .join('')}</div>`;
}

function initials(name) {
  return name.replace(/\(.*?\)/g, '').trim().split(/\s+/).slice(0, 2).map((w) => w[0]).join('').toUpperCase();
}

const back = (to = 'home', label = 'Back') => `<button class="back" data-action="${to}">${icons.chevron}${label}</button>`;

// The home screen's status card, like a scam-call alert: what Thehro can see right now.
function watchState() {
  const ph = state.phone;
  const live = suspiciousCallLive(ph);
  const names = { unknown: 'a call from an unknown number', internet: 'a WhatsApp call', contact: 'a call with a saved contact' };
  let cls = 'ok', title = 'Thehro is watching', text = 'No suspicious call right now. Payments to people you know go straight through.';
  if (live) { cls = 'warn'; title = 'Suspicious call on now'; text = `You are on ${names[ph.call.kind]}. A new or large payment will wait until you hang up.`; }
  else if (ph.call.kind === 'contact') text = `You are on ${names.contact}. That is fine. Pay as usual.`;
  if (ph.screenRecorded || ph.remoteApp) {
    cls = 'warn';
    if (!live) title = 'Check your screen';
    text += ph.screenRecorded ? ' Your screen is being shared, so a caller may be watching.' : ` ${esc(ph.remoteApp)} can let someone control this phone.`;
  }
  const chip = ph.call.kind !== 'none' ? `<span class="live-chip ${live ? 'hot' : ''}"><i></i><span id="watch-timer">${mmss(Date.now() - ph.call.startedAt)}</span> on the call</span>` : '';
  return { cls, html: `<span class="watch-icon">${cls === 'warn' ? icons.phone : icons.shield}</span><div class="watch-text"><b>${title}</b><span>${text}</span></div>${chip}` };
}
function watchCard() {
  const w = watchState();
  return `<div class="watch ${w.cls}" id="watch" role="status">${w.html}</div>`;
}
function refreshWatch() {
  const el = $('#watch');
  if (!el) return;
  const w = watchState();
  const changed = !el.classList.contains(w.cls);
  el.className = `watch ${w.cls}`;
  el.innerHTML = w.html;
  if (changed) { el.classList.remove('bump'); void el.offsetWidth; el.classList.add('bump'); }
}

// A bar from 0 to 100 with the two thresholds marked, filled to this payment's score.
function riskMeter(score, level) {
  const pct = Math.min(100, Math.max(0, score));
  const words = { clear: 'Low risk', check: 'Some risk', hold: 'High risk', block: 'Blocked' };
  return `<div class="meter lvl-${level}" role="img" aria-label="Risk score ${pct} out of 100: ${words[level]}">
    <div class="meter-top"><b>${words[level]}</b><span>${pct} / 100</span></div>
    <div class="meter-bar"><div class="meter-fill" style="--to:${pct}%"></div><i style="left:30%"></i><i style="left:60%"></i></div>
    <div class="meter-scale"><span>Goes through</span><span>Check</span><span>Hold</span></div>
  </div>`;
}

const CAPTIONS = {
  home: "Kamala's home screen. The card at the top shows what Thehro can see right now, such as whether a suspicious call is on. Pick a story below, then pay from the app.",
  scan: 'Scanning a QR. Pick one of the sample codes, or allow the camera and scan a real UPI QR.',
  intent: 'A QR from someone Kamala has never paid. Thehro asks one question, because "scan to receive money" is a common trick.',
  manual: 'Paying a UPI ID typed in by hand.',
  amount: 'Kamala types the amount. Thehro checks the phone only when she taps "Check and pay".',
  check: 'Some risk, not enough to hold. Thehro explains why and makes "Pay anyway" wait five seconds.',
  'hold:waiting-call': 'The payment is held because the call is still on, and the clock does not start until it ends. To see it start, pick "No call (hang up)" below.',
  'hold:countdown': 'The call has ended, so the cooling-off clock is running. If the caller rings back, it starts again. Try "WhatsApp call" below.',
  'hold:ready': 'The wait is over. Kamala can still cancel, or pay through her own UPI app.',
  block: 'A QR code that would take money from Kamala, when she said she is receiving. Thehro blocks it.',
  pay: "Thehro hands the payment to Kamala's own UPI app. It never touches the money itself.",
  paid: 'Back from the UPI app, Thehro asks whether the payment went through, so it learns who Kamala pays.',
  cancelled: 'Cancelled. Nothing was paid. Thehro shows the cyber crime helpline, 1930, in case money already went.',
  pair: "Pairing Priya's phone, so she can make release codes for Kamala's held payments.",
  helper: "Priya's phone. She sees the held payment and can make a 6-digit release code that only works for this payment.",
};
const TITLES = { login: 'Sign in', record: 'Tamper-proof record', home: 'Home', scan: 'Scan a QR', intent: 'Paying or receiving?', manual: 'Pay a UPI ID', amount: 'Amount', check: 'Take a look first',
  hold: 'Payment on hold', block: 'Payment blocked', pay: 'Ready to pay', paid: 'Payment', cancelled: 'Cancelled', pair: 'Trusted person', helper: "Priya's phone" };
const NAV = { home: 'home', scan: 'scan', intent: 'scan', manual: 'manual', amount: 'home', pair: 'pair', helper: 'pair' };

function setCaption(key) {
  const el = $('#caption');
  if (el) el.textContent = CAPTIONS[key] || CAPTIONS[key.split(':')[0]] || '';
}

// Top bar title, language buttons and the highlighted menu item follow the screen.
function updateChrome(screen) {
  const t = $('#appbar-title');
  if (t) t.textContent = TITLES[screen] || 'Thehro';
  const tools = $('#appbar-tools');
  if (tools) tools.innerHTML = langSwitch();
  document.querySelectorAll('[data-nav]').forEach((b) => b.classList.toggle('active', b.dataset.nav === NAV[screen]));
  const app = $('#app');
  if (app) app.dataset.screen = screen;
}

// Demo sign-in. No SMS is sent and no account is made: only this test number and code work.
// A real build would use a phone-auth service (for example Firebase Phone Auth, which also has test numbers).
const DEMO_PHONE = '9876543210';
const DEMO_CODE = '123456';
const EVENT_LABEL = { held: 'Held during a call', released: 'Released', cancelled: 'Cancelled', blocked: 'Blocked receive-money QR' };
let recordCheck = null;

async function logEvent(event, src, note) {
  if (!src) return;
  state.ledger = await append(state.ledger || [], { event, vpa: src.vpa, amount: src.amount, note });
  save();
}

const screens = {
  login() {
    const l = state.login || { step: 'number', phone: '' };
    const number = `<form class="stack" id="login-form">
          <div class="field"><label for="login-phone">Mobile number</label><input id="login-phone" inputmode="numeric" autocomplete="off" maxlength="14" placeholder="98765 43210" value="${esc(l.phone)}" required></div>
          <p class="error" id="login-error" hidden>In demo mode only the test number works: 98765 43210.</p>
          <button class="btn primary" type="submit">Send code</button>
          <button class="btn quiet" type="button" data-action="fill-test">Fill in the test number</button>
        </form>`;
    const code = `<form class="stack" id="otp-form">
          <p>Code sent to +91 ${esc(l.phone.replace(/(\d{5})(\d{5})/, '$1 $2'))}. In demo mode the code is <b>123456</b>.</p>
          <div class="field"><label for="otp">6-digit code</label><input id="otp" inputmode="numeric" autocomplete="one-time-code" maxlength="6" placeholder="000000" required></div>
          <p class="error" id="otp-error" hidden>That code is wrong. In demo mode it is 123456.</p>
          <button class="btn primary" type="submit">Verify and continue</button>
          <button class="btn quiet" type="button" data-action="login-back">Change number</button>
        </form>`;
    return `<section class="screen sheet">
      <div class="sheet-card">
        <span class="demo-badge">Demo mode</span>
        <h1>Sign in with your mobile number</h1>
        <p class="lede">No SMS is sent and no account is made. Use the test number 98765 43210 and the code 123456.</p>
        ${l.step === 'code' ? code : number}
      </div>
    </section>`;
  },

  record() {
    const log = state.ledger || [];
    const rows = log.slice().reverse().map((e) => `<li class="rec-row"><div><b>${esc(EVENT_LABEL[e.event] || e.event)}</b><span>${showINR(e.amount)} to ${esc(e.vpa)}${e.note ? `, ${esc(e.note)}` : ''}</span><small>${new Date(e.at).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' })}</small></div><code title="${e.hash}">#${e.i + 1} ${e.hash.slice(0, 10)}</code></li>`).join('');
    const msg = recordCheck ? `<p class="rec-check ${recordCheck.ok ? 'good' : 'bad'}" role="status">${esc(recordCheck.text)}</p>` : '';
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <h1>Tamper-proof record</h1>
        <p class="lede">Every hold, release and cancel is saved here. Each entry carries a fingerprint (SHA-256) of the one before it, so if anyone edits an old entry, the check below shows exactly where.</p>
        ${log.length ? `<ol class="rec-list">${rows}</ol>` : '<p>Nothing yet. A held, released or cancelled payment will show here.</p>'}
        ${msg}
        <div class="stack">
          <button class="btn primary" data-action="verify-record"${log.length ? '' : ' disabled'}>Check the record</button>
          <button class="btn quiet" data-action="tamper-record"${log.length ? '' : ' disabled'}>See what happens if someone edits it</button>
        </div>
      </div>
    </section>`;
  },

  home() {
    const h = state.helper;
    const pending = state.hold ? `<button class="pending" data-action="open-hold"><span class="pending-icon">${icons.pause}</span><span><b>${showINR(state.hold.amount)} to ${esc(state.hold.name)} is on hold</b><span>Open it to cancel, or see how long is left.</span></span>${icons.chevron}</button>` : '';
    return `<section class="screen home">
      <div class="hello"><h1>Namaste, ${esc(state.user.name)}</h1><p class="lede">Pay the way you always do. Thehro steps in only when a call looks like a scam.</p></div>
      ${watchCard()}
      ${nativeSetup()}
      ${pending}
      <button class="rec-link" data-action="record">Tamper-proof record: ${(state.ledger || []).length} ${(state.ledger || []).length === 1 ? 'entry' : 'entries'}</button>
      <div class="home-grid">
        <div class="home-main">
          <div class="home-actions">
            <button class="tile" data-action="scan"><span class="tile-icon">${icons.scan}</span><span><b>Scan a QR</b><small>A shop, a bill or a person</small></span></button>
            <button class="tile" data-action="manual"><span class="tile-icon alt">${icons.id}</span><span><b>Pay a UPI ID</b><small>Type name@bank</small></span></button>
          </div>
          <section class="panel">
            <div class="panel-title"><h2>People you have paid</h2><span>Payments to them go straight through</span></div>
            <div class="list">${state.history.slice(0, 5).map((p, i) => `
              <button class="row" data-action="pay-known" data-vpa="${esc(p.vpa)}"><span class="avatar a${i % 4}" aria-hidden="true">${esc(initials(p.name))}</span><span class="who"><b>${esc(p.name)}</b><span>${esc(p.vpa)}</span></span><span class="last">Last ${showINR(p.amount)}</span></button>`).join('')}
            </div>
          </section>
        </div>
        <div class="home-side">
          <section class="panel helper-card">
            <div class="helper-top"><div class="avatar big" aria-hidden="true">${esc(h.name[0])}</div><div><b>${esc(h.name)} can step in</b><span>Your ${esc(h.relation)}</span></div></div>
            <p class="hint">If a payment is held, ${esc(h.name)} gets a message and can release it with a code, after talking to you.</p>
            <button class="btn quiet" data-action="pair">Pair ${esc(h.name)}'s phone</button>
          </section>
          <section class="panel how">
            <h2>How Thehro decides</h2>
            <ul>
              <li><span class="how-icon">${icons.phone}</span><span>On a call with an unknown number or on WhatsApp? A new or large payment waits.</span></li>
              <li><span class="how-icon">${icons.clock}</span><span>The wait starts only after you hang up. If they call back, it starts again.</span></li>
              <li><span class="how-icon">${icons.key}</span><span>${esc(h.name)} can release it sooner with a code that works for that payment only.</span></li>
            </ul>
          </section>
        </div>
      </div>
    </section>`;
  },

  scan() {
    return `<section class="screen scan">
      <div class="screen-head">${back()}<h1>Scan a QR code</h1><p class="lede">Point the camera at the QR. Thehro looks at it before your UPI app opens.</p></div>
      <div class="scan-grid">
        <div class="viewfinder" id="viewfinder"><span class="scanline" aria-hidden="true"></span><span id="cam-msg">Starting the camera</span></div>
        <div>
          <h2>Or try a sample QR</h2>
          <div class="samples">${SAMPLES.map((s, i) => `
            <button class="sample" data-action="sample" data-i="${i}"><img src="${qrDataUrl(s.link, 2)}" alt=""><span><b>${esc(s.label)}</b><span class="hint">${esc(s.note)}</span></span>${icons.chevron}</button>`).join('')}
          </div>
        </div>
      </div>
    </section>`;
  },

  intent() {
    const d = state.draft;
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <span class="sheet-icon ask">${icons.question}</span>
        <h1>Are you paying or receiving money?</h1>
        <p class="lede">You scanned a code for <b>${esc(d.name)}</b>${d.amount ? ` with ${showINR(d.amount)} filled in` : ''}.</p>
        <div class="choice">
          <button class="btn primary" data-action="intent" data-intent="pay">I am paying</button>
          <button class="btn" data-action="intent" data-intent="receive">I am receiving money</button>
        </div>
      </div>
    </section>`;
  },

  manual() {
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <h1>Pay a UPI ID</h1>
        <form class="stack" id="manual-form">
          <div class="field"><label for="vpa">UPI ID</label><input id="vpa" name="vpa" autocomplete="off" inputmode="email" placeholder="name@bank" required></div>
          <p class="error" id="manual-error" hidden>That does not look like a UPI ID. It should look like name@bank.</p>
          <button class="btn primary" type="submit">Next</button>
        </form>
      </div>
    </section>`;
  },

  amount() {
    const d = state.draft;
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <div class="payee-head"><span class="avatar big a3" aria-hidden="true">${esc(initials(d.name))}</span><div><h1>${esc(d.name)}</h1><p class="payee">${esc(d.vpa)}</p></div></div>
        <form class="stack" id="amount-form">
          <div class="field amount-field"><label for="amt">Amount</label><div class="amount-wrap"><span>₹</span><input id="amt" class="amount-input" inputmode="decimal" placeholder="0" value="${d.amount ? esc(d.amount) : ''}" required></div></div>
          <p class="hint">Thehro checks what is happening on your phone before your UPI app opens.</p>
          <button class="btn primary" type="submit">Check and pay</button>
        </form>
      </div>
    </section>`;
  },

  check() {
    const d = state.draft, r = state.result;
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <span class="sheet-icon warn">${icons.alert}</span>
        <h1>Take a look first</h1>
        <p class="lede">${showINR(d.amount)} to ${esc(d.name)}</p>
        ${riskMeter(r.score, r.level)}
        <div class="reasons-box"><h2>What Thehro noticed</h2>${reasonList(r.reasons)}</div>
        <button class="btn quiet" data-action="speak-check">${icons.speaker}Hear this</button>
        <div class="choice">
          <button class="btn primary" data-action="cancel">Cancel payment</button>
          <button class="btn wait" data-action="pay-anyway" id="pay-anyway" disabled><span class="wait-fill" aria-hidden="true"></span><span class="wait-label">Pay anyway (5)</span></button>
        </div>
      </div>
    </section>`;
  },

  hold() {
    const hd = state.hold, h = state.helper, lang = state.user.lang;
    const st = holdStatus(hd, state.phone, Date.now(), state.speed);
    const ready = st.phase === 'ready';
    const badge = st.phase === 'waiting-call' ? 'Call still on' : ready ? 'Wait over' : 'Cooling off';
    const title = ready ? 'You can pay now.' : (st.phase === 'countdown' && lang === 'en') ? 'The call has ended. Take a few minutes.' : esc(HOLD_HEADLINE[lang]);
    return `<section class="screen hold phase-${st.phase}">
      <div class="hold-grid">
        <div class="hold-hero">
          <div class="hold-top">${back('home', 'Home')}<span class="hold-badge"><i></i>${badge}</span></div>
          <p class="hold-title" lang="${LANGS[lang].tag}">${title}</p>
          <p class="hold-sub">${ready ? 'The call ended a while ago. Pay only if you still want to.' : `${showINR(hd.amount)} to ${esc(hd.name)} is on hold. No money has left your account.`}</p>
          <div class="timer" aria-live="off">
            <svg class="ring" viewBox="0 0 120 120" aria-hidden="true"><circle class="ring-track" cx="60" cy="60" r="52"/><circle class="ring-bar" id="ring-bar" cx="60" cy="60" r="52" style="stroke-dashoffset:${ringOffset(st)}"/></svg>
            <div class="timer-inner"><span class="digits" id="clock-digits">${clockDigits(st)}</span><span class="timer-unit">${st.phase === 'waiting-call' ? 'on the call' : ready ? 'done' : 'left'}</span></div>
          </div>
          <p class="what" id="clock-what">${clockWhat(st)}</p>
          <div class="stack">
            ${ready ? `<button class="btn go" data-action="release-timer">Continue to pay</button>` : ''}
            <button class="btn primary" data-action="cancel">Cancel payment</button>
            ${ready ? '' : `<button class="btn" data-action="ask-helper">Ask ${esc(h.name)} to check</button>`}
          </div>
        </div>
        <div class="hold-side">
          <div class="card">
            <h2>Why Thehro stopped this</h2>
            ${riskMeter(hd.score ?? hd.reasons.reduce((s, r) => s + r.points, 0), 'hold')}
            ${reasonList(hd.reasons)}
            <button class="btn quiet hear" data-action="speak-hold">${icons.speaker}Hear why</button>
          </div>
          ${ready ? '' : `<form class="card stack" id="code-form">
            <label for="code"><b>Got a code from ${esc(h.name)}?</b></label>
            <div class="code-entry"><input id="code" inputmode="numeric" maxlength="6" autocomplete="one-time-code" placeholder="000000" ${state.codeTries >= 3 ? 'disabled' : ''}><button class="btn primary" type="submit" ${state.codeTries >= 3 ? 'disabled' : ''}>Release</button></div>
            <p class="error" id="code-error" ${state.codeTries ? '' : 'hidden'}>${state.codeTries >= 3 ? `Three wrong codes. Wait for the timer, or ask ${esc(h.name)} again.` : 'That code does not match this payment. Check it with ' + esc(h.name) + '.'}</p>
          </form>`}
          <button class="btn quiet demo-link" data-action="helper-demo">See ${esc(h.name)}'s phone (demo)</button>
        </div>
      </div>
    </section>`;
  },

  block() {
    return `<section class="screen block">
      <div class="block-card">
        <span class="sheet-icon stop">${icons.stop}</span>
        <h1>Stop. This QR code takes money from you.</h1>
        <p class="hold-sub">Scanning a QR code can only send money from your account. Nobody needs your PIN to pay you. If a buyer says "scan to receive", it is a scam.</p>
        <p class="block-who">${esc(state.draft.name)} (${esc(state.draft.vpa)}) asked for ${state.draft.amount ? showINR(state.draft.amount) : 'money'}.</p>
        <button class="btn" data-action="speak-block">${icons.speaker}Hear this</button>
        <div class="choice">
          <button class="btn primary" data-action="cancel">Do not pay</button>
          <button class="btn" data-action="intent" data-intent="pay">I made a mistake, I am paying</button>
        </div>
      </div>
    </section>`;
  },

  pay() {
    const p = state.released;
    const link = buildUpiLink(p);
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <span class="sheet-icon ok">${icons.shield}</span>
        <h1>Ready to pay</h1>
        <p class="amount-big">${showINR(p.amount)}</p><p class="payee">${esc(p.name)} · ${esc(p.vpa)}</p>
        <p class="lede">${p.via === 'helper' ? `${esc(state.helper.name)} released this payment.` : p.via === 'timer' ? 'The hold ended after your call.' : p.via === 'check' ? 'You chose to pay after the check.' : 'Nothing on your phone looks like a scam right now.'} Your UPI app will open with these details. It asks for your PIN as usual.</p>
        <div class="stack">
          <a class="btn go" href="${esc(link)}" data-action="opened-upi">Open my UPI app</a>
          <p class="small">On a computer this link does nothing. On an Android phone it opens Google Pay, PhonePe, Paytm or BHIM.</p>
          <button class="btn quiet" data-action="cancel">Cancel</button>
        </div>
      </div>
    </section>`;
  },

  paid() {
    return `<section class="screen sheet done">
      <div class="sheet-card">
        <div class="mark">${icons.tick}</div>
        <h1>Did the payment go through?</h1>
        <p class="lede">Thehro will remember ${esc(state.released.name)}, so next time it will not ask.</p>
        <div class="choice">
          <button class="btn primary" data-action="paid-yes">Yes, it went through</button>
          <button class="btn" data-action="home">No, I did not pay</button>
        </div>
      </div>
    </section>`;
  },

  cancelled() {
    return `<section class="screen sheet done">
      <div class="sheet-card">
        <div class="mark neutral">${icons.tick}</div>
        <h1>Payment cancelled</h1>
        <p class="lede">No money left your account.</p>
        <div class="helpline">
          <h2>Already sent money to a caller?</h2>
          <p>Call <a href="tel:1930">1930</a>, the national cyber crime helpline, straight away, or report it at cybercrime.gov.in. The sooner you report, the better the chance the bank can stop the money.</p>
        </div>
        <button class="btn primary" data-action="home">Done</button>
      </div>
    </section>`;
  },

  pair() {
    const h = state.helper;
    const link = `${baseUrl()}#pair=${encodePayload({ s: h.secret, n: state.user.name })}`;
    return `<section class="screen sheet">
      <div class="sheet-card pair-card">
        <div>
          ${back()}
          <h1>Pair ${esc(h.name)}'s phone</h1>
          <p class="lede">Open the camera on ${esc(h.name)}'s phone and scan this code. That phone keeps a copy of a secret key. Release codes are made from that key, so only that phone can make them. Nothing goes to a server.</p>
          <p class="small">Do this once, sitting together. Anyone who sees this code could make release codes, so do not share a photo of it.</p>
        </div>
        <div class="qr-box"><img src="${qrDataUrl(link, 4)}" alt="Pairing QR code"></div>
      </div>
    </section>`;
  },
};

function reasonList(reasons) {
  return `<ul class="reasons">${reasons.map((r) => `<li><span class="pts">+${r.points}</span><span>${esc(r.text)}</span></li>`).join('')}</ul>`;
}

// The ring around the clock: full while the call is on, emptying as the wait runs down.
const RING = 2 * Math.PI * 52;
function ringOffset(st) {
  if (st.phase !== 'countdown') return 0;
  const total = state.hold.minutes * MIN;
  return (RING * (1 - Math.max(0, Math.min(1, st.remainingMs / total)))).toFixed(1);
}

function clockDigits(st) {
  if (st.phase === 'waiting-call') return mmss(Date.now() - (state.phone.call.startedAt || Date.now()));
  return mmss(st.remainingMs);
}
function clockWhat(st) {
  if (st.phase === 'waiting-call') {
    const kind = state.phone.call.kind === 'internet' ? 'WhatsApp call' : 'call with an unknown number';
    return `You are still on this ${kind}. The ${state.hold.minutes}-minute wait starts when you hang up.`;
  }
  if (st.phase === 'countdown') return `If they call again, the wait starts over.${state.speed > 1 ? ' (Demo speed.)' : ''}`;
  return 'The wait is over.';
}

/* ---------- The trusted person's phone ---------- */

async function renderHelper(req, secret, elderName, demo) {
  const phone = $('#phone');
  const ok = Boolean(secret);
  setCaption('helper');
  phone.scrollTop = 0;
  window.scrollTo(0, 0);
  updateChrome('helper');
  phone.innerHTML = `<section class="screen helper">
    <div class="helper-banner">${demo ? `<button class="back" data-action="open-hold">${icons.chevron}Back to Kamala's phone</button>` : ''}<span>You are looking at ${demo ? 'Priya' : 'your'}'s phone${ok ? `, paired with ${esc(elderName)}` : ', not paired'}</span></div>
    <div class="helper-grid">
      <div class="card">
        <span class="sheet-icon warn">${icons.pause}</span>
        <h1>${esc(elderName)}'s phone stopped a payment</h1>
        <div class="facts">
          <div class="fact"><span>Amount</span><b>${showINR(req.amount)}</b></div>
          <div class="fact"><span>To</span><b>${esc(req.name)}<br>${esc(req.vpa)}</b></div>
          <div class="fact"><span>During</span><b>${req.callMins ? `a ${esc(req.callMins)}-minute ${req.callKind === 'internet' ? 'WhatsApp call' : 'call from an unknown number'}` : 'no call'}</b></div>
          <div class="fact"><span>Paid before?</span><b>${req.newPayee ? 'Never' : 'Yes'}</b></div>
        </div>
      </div>
      <div class="card stack">
        <p><b>Call ${esc(elderName)} before you do anything.</b> If someone told ${esc(elderName)} to send this money on a call, it is almost certainly a scam. Police and banks never ask for money on a call.</p>
        ${ok ? `<label class="check big"><input type="checkbox" id="spoke"> I spoke to ${esc(elderName)} and I know who this money is for</label>
        <button class="btn primary" id="show-code" disabled>Show release code</button>
        <div id="code-slot"></div>` : `<p class="error">This phone is not paired with ${esc(elderName)}'s Thehro, so it cannot make a release code.</p>`}
        <button class="btn quiet" id="tell-cancel">Ask ${esc(elderName)} to cancel</button>
      </div>
    </div>
  </section>`;
  const spoke = $('#spoke');
  if (spoke) {
    spoke.addEventListener('change', () => { $('#show-code').disabled = !spoke.checked; });
    $('#show-code').addEventListener('click', async () => {
      const code = await releaseCode(secret, req);
      $('#code-slot').innerHTML = `<p class="release-code" aria-label="Release code">${code.slice(0, 3)} ${code.slice(3)}</p><p class="hint">Read this out to ${esc(elderName)} yourself. It works only for this payment.</p>`;
    });
  }
  $('#tell-cancel').addEventListener('click', () => {
    $('#tell-cancel').textContent = `Tell ${elderName} on the phone: "Press Cancel payment."`;
  });
}

/* ---------- No text cursor outside typing fields ---------- */
// A click on a heading or a card should never leave a blinking cursor behind (Chrome shows one
// when caret browsing is on). Dragging to select text still works.
const typing = (el) => el && (el.matches?.('input, textarea, select') || el.isContentEditable);
document.addEventListener('mouseup', () => {
  const s = getSelection();
  if (s && s.isCollapsed && !typing(document.activeElement)) s.removeAllRanges();
});

/* ---------- Rendering and actions ---------- */

function render() {
  stopCamera();
  if (!state.signedIn) state.screen = 'login';
  const phone = $('#phone');
  phone.innerHTML = screens[state.screen]();
  updateChrome(state.screen);
  lastPhase = state.hold ? holdStatus(state.hold, state.phone, Date.now(), state.speed).phase : null;
  setCaption(state.screen === 'hold' && lastPhase ? `hold:${lastPhase}` : state.screen);
  if (state.screen === 'scan') startCamera();
  if (state.screen === 'check') startPayAnywayCountdown();
  save();
}

function go(screen) { state.screen = screen; render(); window.scrollTo(0, 0); $('#phone').scrollTop = 0; }

// The "paying or receiving?" question is only for QR codes from someone you have never paid,
// because "scan this to receive money" is the trap.
function startPayment(payee, fromQr = false) {
  state.draft = { vpa: payee.vpa, name: payee.name || payee.vpa, amount: payee.amount || null, intent: null };
  if (!fromQr || isKnownPayee(payee.vpa, state.history)) state.draft.intent = 'pay';
  go(state.draft.intent ? 'amount' : 'intent');
}

function runCheck() {
  const d = state.draft;
  const r = assess(d, state.phone, state.history, Date.now());
  state.result = r;
  if (r.level === 'block') { logEvent('blocked', d, 'Receive-money QR'); return go('block'); }
  if (r.level === 'clear') return release('clear');
  if (r.level === 'check') return go('check');
  const mins = callMinutes(state.phone, Date.now());
  state.hold = tickHold({
    id: newRequestId(), vpa: d.vpa, name: d.name, amount: d.amount, minutes: r.holdMinutes,
    clockStartedAt: null, reasons: r.reasons, score: r.score, callKind: state.phone.call.kind, callMins: mins,
    newPayee: !isKnownPayee(d.vpa, state.history), createdAt: Date.now(),
  }, state.phone, Date.now());
  state.codeTries = 0;
  logEvent('held', d, `risk ${r.score}/100`);
  go('hold');
  sayHold();
}

function release(via) {
  const src = state.hold || state.draft;
  const how = { helper: "early, with Priya's code", timer: 'after the wait', check: 'after the check' }[via];
  if (how) logEvent('released', src, how);
  state.released = { vpa: src.vpa, name: src.name, amount: src.amount, via };
  state.hold = null;
  go('pay');
}

function sayHold() {
  const hd = state.hold;
  if (!hd) return;
  const callKind = suspiciousCallLive(state.phone) ? state.phone.call.kind : 'ended';
  speak(holdScript(state.user.lang, { name: state.user.name, amount: hd.amount, helper: state.helper.name, minutes: hd.minutes, callKind }), state.user.lang);
}

function helperRequest() {
  const hd = state.hold;
  return { id: hd.id, vpa: hd.vpa, name: hd.name, amount: hd.amount, callKind: hd.callKind, callMins: Math.max(hd.callMins, callMinutes(state.phone, Date.now())), newPayee: hd.newPayee };
}

async function askHelper() {
  const req = helperRequest();
  const url = `${baseUrl()}#help=${encodePayload({ ...req, by: state.user.name })}`;
  const text = `${state.user.name}'s Thehro stopped a payment of ${formatINR(req.amount)} to ${req.vpa}${req.callMins ? ` during a ${req.callMins}-minute call` : ''}. Please call ${state.user.name} before you do anything.`;
  if (navigator.share) {
    try { await navigator.share({ title: 'Thehro: a payment is on hold', text, url }); return; } catch { /* user closed the share sheet */ }
  }
  window.open(`https://wa.me/?text=${encodeURIComponent(text + ' ' + url)}`, '_blank', 'noopener');
}

let payAnywayTimer = null;
function startPayAnywayCountdown() {
  clearInterval(payAnywayTimer);
  let left = 5;
  payAnywayTimer = setInterval(() => {
    const b = $('#pay-anyway');
    if (!b) return clearInterval(payAnywayTimer);
    left--;
    const l = b.querySelector('.wait-label') || b;
    if (left <= 0) { b.disabled = false; l.textContent = 'Pay anyway'; clearInterval(payAnywayTimer); } else l.textContent = `Pay anyway (${left})`;
  }, 1000);
  speak(checkScript(state.user.lang, { name: state.user.name, amount: state.draft.amount }), state.user.lang);
}

document.addEventListener('click', (e) => {
  const el = e.target.closest('[data-action]');
  if (!el || !el.closest('#phone, .app-nav, .appbar')) return;
  const a = el.dataset.action;
  if (a !== 'opened-upi') e.preventDefault();
  switch (a) {
    case 'home': return go('home');
    case 'scan': return go('scan');
    case 'manual': return go('manual');
    case 'pair': return go('pair');
    case 'open-hold': return go(state.hold ? 'hold' : 'home');
    case 'lang': state.user.lang = el.dataset.lang; render(); if (state.screen === 'hold') sayHold(); return;
    case 'sample': return startPayment(parseUpi(SAMPLES[Number(el.dataset.i)].link), true);
    case 'pay-known': { const p = state.history.find((h) => h.vpa === el.dataset.vpa); return startPayment({ vpa: p.vpa, name: p.name }); }
    case 'intent':
      state.draft.intent = el.dataset.intent;
      if (el.dataset.intent === 'receive') return runCheck();
      return go('amount');
    case 'cancel': logEvent('cancelled', state.hold || state.draft, ''); state.hold = null; state.draft = null; globalThis.speechSynthesis?.cancel(); NATIVE?.stopSpeaking(); return go('cancelled');
    case 'pay-anyway': return release('check');
    case 'release-timer': return release('timer');
    case 'ask-helper': return askHelper();
    case 'helper-demo': return renderHelper(helperRequest(), state.helper.secret, state.user.name, true);
    case 'speak-hold': return sayHold();
    case 'speak-check': return speak(checkScript(state.user.lang, { name: state.user.name, amount: state.draft.amount }), state.user.lang);
    case 'speak-block': return speak(blockScript(state.user.lang, { name: state.user.name }), state.user.lang);
    case 'opened-upi': setTimeout(() => go('paid'), 400); return;
    case 'record': recordCheck = null; return go('record');
    case 'verify-record': verify(state.ledger || []).then((v) => { recordCheck = v.ok ? { ok: true, text: `All ${state.ledger.length} entries match. Nothing has been changed.` } : { ok: false, text: `Entry ${v.badAt + 1} does not match. Someone changed the record.` }; render(); }); return;
    case 'tamper-record': {
      const copy = (state.ledger || []).map((x) => ({ ...x }));
      if (!copy.length) return;
      const was = copy[0].amount;
      copy[0].amount = Math.max(1, Math.round(was / 10));
      verify(copy).then((v) => { recordCheck = { ok: v.ok, text: `Test: changing entry 1 from ${showINR(was)} to ${showINR(copy[0].amount)} breaks the check at entry ${v.badAt + 1}. The real record is untouched.` }; render(); });
      return;
    }
    case 'fill-test': { const i = $('#login-phone'); if (i) i.value = '98765 43210'; return; }
    case 'login-back': state.login = { step: 'number', phone: '' }; return render();
    case 'native-setup': NATIVE?.setup(); return;
    case 'live-signals': state.manual = false; readNative(true); syncPanel(); return;
    case 'paid-yes': {
      const p = state.released;
      state.history = [{ vpa: p.vpa, name: p.name, amount: p.amount }, ...state.history.filter((h) => h.vpa !== p.vpa)];
      state.released = null;
      return go('home');
    }
  }
});

document.addEventListener('submit', async (e) => {
  e.preventDefault();
  const f = e.target;
  if (f.id === 'login-form') {
    const phone = $('#login-phone').value.replace(/\D/g, '').replace(/^91(?=\d{10}$)/, '');
    if (phone !== DEMO_PHONE) { $('#login-error').hidden = false; return; }
    state.login = { step: 'code', phone };
    return render();
  }
  if (f.id === 'otp-form') {
    if ($('#otp').value.trim() !== DEMO_CODE) { $('#otp-error').hidden = false; return; }
    state.signedIn = true;
    state.user.phone = state.login.phone;
    state.login = { step: 'number', phone: '' };
    return go('home');
  }
  if (f.id === 'manual-form') {
    const vpa = f.elements.namedItem('vpa').value.trim().toLowerCase();
    if (!isVpa(vpa)) { $('#manual-error').hidden = false; return; }
    const known = state.history.find((h) => h.vpa === vpa);
    return startPayment({ vpa, name: known ? known.name : vpa });
  }
  if (f.id === 'amount-form') {
    const amount = Number(String($('#amt').value).replace(/[^\d.]/g, ''));
    if (!(amount > 0) || amount > 100000) { $('#amt').setCustomValidity('Enter an amount between 1 and 1,00,000'); $('#amt').reportValidity(); $('#amt').setCustomValidity(''); return; }
    state.draft.amount = amount;
    return runCheck();
  }
  if (f.id === 'code-form') {
    const ok = await checkCode(state.helper.secret, state.hold, $('#code').value);
    if (ok) return release('helper');
    state.codeTries++;
    render();
  }
});

/* ---------- Camera ---------- */

async function startCamera() {
  const msg = $('#cam-msg');
  if (!navigator.mediaDevices?.getUserMedia) { msg.textContent = 'No camera here. Use a sample QR below.'; return; }
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' }, audio: false });
    if (state.screen !== 'scan') { stream.getTracks().forEach((t) => t.stop()); return; }
    const video = document.createElement('video');
    video.setAttribute('playsinline', '');
    video.muted = true;
    video.srcObject = stream;
    $('#viewfinder').prepend(video);
    await video.play();
    msg.textContent = '';
    const detector = 'BarcodeDetector' in window ? new window.BarcodeDetector({ formats: ['qr_code'] }) : null;
    const canvas = document.createElement('canvas');
    const ctx = canvas.getContext('2d', { willReadFrequently: true });
    camera = { stream, timer: setInterval(async () => {
      let text = null;
      if (detector) {
        const codes = await detector.detect(video).catch(() => []);
        text = codes[0]?.rawValue || null;
      } else if (window.jsQR && video.videoWidth) {
        canvas.width = video.videoWidth; canvas.height = video.videoHeight;
        ctx.drawImage(video, 0, 0);
        const img = ctx.getImageData(0, 0, canvas.width, canvas.height);
        text = window.jsQR(img.data, img.width, img.height)?.data || null;
      }
      if (!text) return;
      const p = parseUpi(text);
      if (p) { stopCamera(); startPayment(p, true); } else if (msg) msg.textContent = 'That QR code is not a UPI payment code.';
    }, 350) };
  } catch {
    msg.textContent = 'The camera is blocked or missing. Use a sample QR below.';
  }
}
function stopCamera() {
  if (!camera) return;
  clearInterval(camera.timer);
  camera.stream.getTracks().forEach((t) => t.stop());
  camera = null;
}

/* ---------- The phone situation panel (simulated signals) ---------- */

function setCall(kind, minsAgo = 0) {
  state.phone.call = kind === 'none' ? { kind: 'none', startedAt: null } : { kind, startedAt: Date.now() - minsAgo * MIN };
  syncPanel();
}

function setMessage(text) {
  state.phone.message = text;
  if (text.trim()) {
    const p = predict(model, text);
    state.phone.messageScore = p.probability;
    state.phone.messageTop = p.top;
  } else {
    state.phone.messageScore = 0;
    state.phone.messageTop = [];
  }
  syncPanel();
}

function syncPanel() {
  const ph = state.phone;
  document.querySelectorAll('input[name="call"]').forEach((r) => { r.checked = r.value === ph.call.kind; });
  document.querySelectorAll('input[name="speed"]').forEach((r) => { r.checked = Number(r.value) === state.speed; });
  $('#screen-rec').checked = ph.screenRecorded;
  $('#remote-app').checked = Boolean(ph.remoteApp);
  if ($('#message').value !== ph.message) $('#message').value = ph.message;
  const out = $('#model-out');
  if (!ph.message.trim()) out.textContent = 'The on-device text model has nothing to read.';
  else out.innerHTML = `Scam-script likelihood <b>${Math.round(ph.messageScore * 100)}%</b>${ph.messageTop.length ? `, mostly because of: ${ph.messageTop.map(esc).join(', ')}` : ''}. Worked out on this device.`;
  updateCallLabel();
  refreshWatch();
  save();
}

function updateCallLabel() {
  const ph = state.phone;
  const names = { unknown: 'Unknown number', internet: 'WhatsApp call', contact: 'Saved contact' };
  const label = ph.call.kind === 'none' ? 'Not on a call' : `${names[ph.call.kind]}, ${mmss(Date.now() - ph.call.startedAt)} so far`;
  $('#call-length').textContent = label;
  $('#situation-summary').textContent = ph.call.kind === 'none' ? 'No call' : label;
}

function applyPreset(name) {
  const p = PRESETS[name];
  state.phone.screenRecorded = p.screenRecorded;
  state.phone.remoteApp = p.remoteApp;
  setCall(p.call.kind, p.call.minsAgo || 0);
  setMessage(p.message);
  state.hold = null;
  go('home');
}

function wirePanel() {
  // In the app, touching the Demo panel switches from the phone's real signals to made-up ones.
  if (NATIVE) {
    $('#situation-body').addEventListener('change', markManual, true);
    $('#situation-body').addEventListener('click', (e) => { if (e.target.closest('[data-preset],[data-call-shift]')) markManual(); }, true);
    const note = $('.situation-note');
    if (note) note.textContent = 'In the app, Thehro reads the call and screen from this phone. Change anything here to try a made-up story instead.';
  }
  document.querySelectorAll('[data-preset]').forEach((b) => b.addEventListener('click', () => applyPreset(b.dataset.preset)));
  document.querySelectorAll('input[name="call"]').forEach((r) => r.addEventListener('change', () => setCall(r.value, 0)));
  document.querySelectorAll('[data-call-shift]').forEach((b) => b.addEventListener('click', () => {
    if (state.phone.call.kind === 'none') return;
    state.phone.call.startedAt = Math.min(Date.now(), state.phone.call.startedAt - Number(b.dataset.callShift) * MIN);
    syncPanel();
  }));
  document.querySelectorAll('input[name="speed"]').forEach((r) => r.addEventListener('change', () => { state.speed = Number(r.value); save(); }));
  $('#screen-rec').addEventListener('change', (e) => { state.phone.screenRecorded = e.target.checked; refreshWatch(); save(); });
  $('#remote-app').addEventListener('change', (e) => { state.phone.remoteApp = e.target.checked ? 'AnyDesk' : null; refreshWatch(); save(); });
  let t;
  $('#message').addEventListener('input', (e) => { clearTimeout(t); t = setTimeout(() => setMessage(e.target.value), 200); });
  $('#reset').addEventListener('click', () => { localStorage.removeItem(STORE); state = freshState(); syncPanel(); go('home'); });
  $('#situation-toggle').addEventListener('click', () => setPanel(true));
  $('#situation-close').addEventListener('click', () => setPanel(false));
  $('#scrim').addEventListener('click', () => setPanel(false));
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && $('#situation').classList.contains('open')) setPanel(false); });
  // Picking a story on a small screen closes the panel, so you see what changed.
  document.querySelectorAll('[data-preset]').forEach((b) => b.addEventListener('click', () => { if (!wide()) setPanel(false); }));
}

const wide = () => window.matchMedia?.('(min-width: 1440px)').matches;
function setPanel(open) {
  $('#situation').classList.toggle('open', open);
  $('#app').classList.toggle('demo-open', open);
  $('#situation-toggle').setAttribute('aria-expanded', String(open));
}

/* ---------- Inside the Android app: the phone's real signals ---------- */

let nativeInfo = null;
let nativeLast = '';
function markManual() { if (NATIVE && !state.manual) { state.manual = true; refreshLiveButton(); } }
function refreshLiveButton() { const b = $('#live-signals'); if (b) b.hidden = !(NATIVE && state.manual); }

// Reads call state, screen sharing and remote-control apps from the phone, once a second.
function readNative(force = false) {
  if (!NATIVE) return false;
  let raw;
  try { raw = NATIVE.situation() || '{}'; nativeInfo = JSON.parse(raw); } catch { return false; }
  refreshLiveButton();
  if (state.manual || !nativeInfo.callKind || (!force && raw === nativeLast)) return false;
  nativeLast = raw;
  const ph = state.phone;
  const kind = nativeInfo.callKind;
  ph.call = kind === 'none' ? { kind: 'none', startedAt: null } : { kind, startedAt: nativeInfo.callStartedAt || Date.now() };
  ph.screenRecorded = Boolean(nativeInfo.screenRecorded);
  ph.remoteApp = nativeInfo.remoteApp || null;
  return true;
}

// What the phone still needs before Thehro can see calls.
function nativeSetup() {
  if (!NATIVE || !nativeInfo || (nativeInfo.screeningOn && nativeInfo.phoneState)) return '';
  return `<button class="pending setup" data-action="native-setup"><span class="pending-icon">${icons.phone}</span><span><b>Let Thehro notice calls</b><span>It never blocks, records or reads a call. It only sees when one starts and ends.</span></span>${icons.chevron}</button>`;
}

window.addEventListener('thehro-native', () => { readNative(true); syncPanel(); if (state.screen === 'home') render(); });

/* ---------- The clock ---------- */

setInterval(() => {
  if (readNative()) syncPanel();
  updateCallLabel();
  if (!state.hold) return;
  state.hold = tickHold(state.hold, state.phone, Date.now());
  if (state.screen !== 'hold') return;
  const st = holdStatus(state.hold, state.phone, Date.now(), state.speed);
  if (st.phase !== lastPhase) {
    const typed = $('#code')?.value;
    render();
    if (typed && $('#code')) $('#code').value = typed;
    return;
  }
  const d = $('#clock-digits'), w = $('#clock-what');
  if (d) d.textContent = clockDigits(st);
  if (w) w.textContent = clockWhat(st);
}, 1000);

// Moves the hold ring smoothly and keeps the call timer on the home card live.
setInterval(() => {
  const t = $('#watch-timer');
  if (t && state.phone.call.startedAt) t.textContent = mmss(Date.now() - state.phone.call.startedAt);
  if (state.hold && state.screen === 'hold') {
    const bar = $('#ring-bar');
    if (bar) bar.style.strokeDashoffset = ringOffset(holdStatus(state.hold, state.phone, Date.now(), state.speed));
  }
}, 1000);

/* ---------- Start ---------- */

function boot() {
  const hash = location.hash;
  if (hash.startsWith('#pair=')) {
    const p = decodePayload(hash.slice(6));
    if (p?.s) {
      localStorage.setItem(HELPER_STORE, JSON.stringify({ secret: p.s, elder: p.n }));
      $('#phone').innerHTML = `<section class="screen done"><div class="mark">${icons.tick}</div><h1>Paired with ${esc(p.n)}</h1><p class="lede">If ${esc(p.n)}'s phone holds a payment, the message you get will open here, and this phone can make the release code.</p></section>`;
      history.replaceState(null, '', baseUrl());
      $('#situation').hidden = true;
      return;
    }
  }
  if (hash.startsWith('#help=')) {
    const req = decodePayload(hash.slice(6));
    const paired = JSON.parse(localStorage.getItem(HELPER_STORE) || 'null');
    if (req) {
      $('#situation').hidden = true;
      return renderHelper(req, paired?.secret || null, req.by || paired?.elder || 'Your family member', false);
    }
  }
  wirePanel();
  readNative(true);
  syncPanel();
  render();
  if (wide() && !NATIVE) setPanel(true);
  // A upi://pay link or a shared message, handed over by the Android app (or any link to #upi= / #msg=).
  if (hash.startsWith('#upi=') || hash.startsWith('#msg=')) {
    history.replaceState(null, '', location.href.split('#')[0]);
    let text = '';
    try { text = decodeURIComponent(hash.slice(5)); } catch { /* bad link */ }
    if (hash.startsWith('#msg=')) { markManual(); setMessage(text.slice(0, 2000)); go('home'); }
    else if (state.hold) go('hold');
    else { const p = parseUpi(text); if (p) startPayment(p, true); }
  }
  if (!NATIVE && 'serviceWorker' in navigator && location.protocol === 'https:') navigator.serviceWorker.register('sw.js').catch(() => {});
}

boot();
