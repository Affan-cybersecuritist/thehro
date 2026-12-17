import { assess, tickHold, holdStatus, callMinutes, suspiciousCallLive, isKnownPayee } from './risk.js';
import { parseUpi, buildUpiLink, isVpa, showINR, formatINR } from './upi.js';
import { newSecret, newRequestId, releaseCode, checkCode, encodePayload, decodePayload } from './release.js';
import { train, predict } from './classifier.js';
import { SCAM, NORMAL } from './messages.js';
import { LANGS, holdScript, blockScript, checkScript, speak } from './voice.js';
import { normalizeLang, t, holdTitleText, reasonText } from './i18n.js';
import qrcode from '../vendor/qrcode.mjs';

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
  };
}

let state = load();
let camera = null;
let lastPhase = null;

function load() {
  try {
    const saved = JSON.parse(localStorage.getItem(STORE));
    if (saved && saved.user) {
      saved.user.lang = normalizeLang(saved.user.lang);
      return saved;
    }
  } catch { /* first visit */ }
  return freshState();
}
function save() { localStorage.setItem(STORE, JSON.stringify(state)); }

const $ = (sel, root = document) => root.querySelector(sel);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const mmss = (ms) => { const s = Math.ceil(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; };
const baseUrl = () => location.href.split('#')[0];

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
  tick: '<svg width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>',
};

const lang = () => normalizeLang(state.user.lang);

function langSwitch() {
  const cur = lang();
  return `<div class="lang" role="group" aria-label="${esc(t(cur, 'langGroupLabel'))}">${Object.entries(LANGS)
    .map(([k, v]) => `<button type="button" data-action="lang" data-lang="${k}" aria-pressed="${cur === k}">${v.label}</button>`)
    .join('')}</div>`;
}

function topbarBack(action = 'home', labelKey = 'back', extraAttr = '') {
  return `<div class="topbar"><button class="back" data-action="${action}"${extraAttr}>${esc(t(lang(), labelKey))}</button>${langSwitch()}</div>`;
}

const screens = {
  home() {
    const l = lang();
    const h = state.helper;
    const pending = state.hold ? `<button class="btn primary" data-action="open-hold">${esc(t(l, 'pendingHold'))}</button>` : '';
    return `<section class="screen">
      <div class="topbar"><div class="wordmark">Thehro<small>${esc(t(l, 'namaste', state.user.name))}</small></div>${langSwitch()}</div>
      ${pending}
      <div class="home-actions">
        <button class="btn" data-action="scan">${icons.scan}${esc(t(l, 'scanQr'))}</button>
        <button class="btn" data-action="manual">${icons.id}${esc(t(l, 'payUpiId'))}</button>
      </div>
      <div>
        <h2>${esc(t(l, 'peoplePaid'))}</h2>
        <div class="list">${state.history.slice(0, 5).map((p) => `
          <button class="row" data-action="pay-known" data-vpa="${esc(p.vpa)}"><div><b>${esc(p.name)}</b><span>${esc(p.vpa)}</span></div><span>${esc(t(l, 'lastPaid', showINR(p.amount)))}</span></button>`).join('')}
        </div>
      </div>
      <div class="helper-card push">
        <div class="avatar" aria-hidden="true">${esc(h.name[0])}</div>
        <div><b>${esc(t(l, 'helperCanStepIn', h.name))}</b><div class="hint">${esc(t(l, 'helperDesc', h.name))}</div></div>
      </div>
      <button class="btn quiet" data-action="pair">${esc(t(l, 'pairHelperPhone', h.name))}</button>
    </section>`;
  },

  scan() {
    const l = lang();
    const notes = t(l, 'sampleNotes');
    return `<section class="screen">
      ${topbarBack()}
      <h1>${esc(t(l, 'scanTitle'))}</h1>
      <div class="viewfinder" id="viewfinder"><span id="cam-msg">${esc(t(l, 'startingCamera'))}</span></div>
      <h2>${esc(t(l, 'orSampleQr'))}</h2>
      <div class="samples">${SAMPLES.map((s, i) => `
        <button class="sample" data-action="sample" data-i="${i}"><img src="${qrDataUrl(s.link, 2)}" alt=""><div><b>${esc(s.label)}</b><div class="hint">${esc(notes[i] || s.note)}</div></div></button>`).join('')}
      </div>
    </section>`;
  },

  intent() {
    const l = lang();
    const d = state.draft;
    return `<section class="screen">
      ${topbarBack()}
      <h1>${esc(t(l, 'intentTitle'))}</h1>
      <p class="lede">${t(l, 'intentLede', esc(d.name), d.amount ? showINR(d.amount) : '')}</p>
      <div class="stack push">
        <button class="btn primary" data-action="intent" data-intent="pay">${esc(t(l, 'paying'))}</button>
        <button class="btn" data-action="intent" data-intent="receive">${esc(t(l, 'receiving'))}</button>
      </div>
    </section>`;
  },

  manual() {
    const l = lang();
    return `<section class="screen">
      ${topbarBack()}
      <h1>${esc(t(l, 'manualTitle'))}</h1>
      <form class="stack" id="manual-form">
        <div class="field"><label for="vpa">${esc(t(l, 'upiIdLabel'))}</label><input id="vpa" name="vpa" autocomplete="off" inputmode="email" placeholder="${esc(t(l, 'upiPlaceholder'))}" required></div>
        <p class="error" id="manual-error" hidden>${esc(t(l, 'manualError'))}</p>
        <button class="btn primary" type="submit">${esc(t(l, 'next'))}</button>
      </form>
    </section>`;
  },

  amount() {
    const l = lang();
    const d = state.draft;
    return `<section class="screen">
      ${topbarBack()}
      <div><h1>${esc(d.name)}</h1><p class="payee">${esc(d.vpa)}</p></div>
      <form class="stack" id="amount-form">
        <div class="field"><label for="amt">${esc(t(l, 'amountLabel'))}</label><input id="amt" class="amount-input" inputmode="decimal" placeholder="₹0" value="${d.amount ? esc(d.amount) : ''}" required></div>
        <p class="hint">${esc(t(l, 'amountHint'))}</p>
        <button class="btn primary push" type="submit">${esc(t(l, 'checkAndPay'))}</button>
      </form>
    </section>`;
  },

  check() {
    const l = lang();
    const d = state.draft, r = state.result;
    return `<section class="screen">
      ${topbarBack()}
      <div class="check-banner"><h1>${esc(t(l, 'checkTitle'))}</h1><p class="lede">${esc(t(l, 'toPayee', showINR(d.amount), d.name))}</p></div>
      ${reasonList(r.reasons)}
      <button class="btn quiet" data-action="speak-check">${icons.speaker}${esc(t(l, 'hearThis'))}</button>
      <p class="hint" id="voice-msg" hidden></p>
      <div class="stack push">
        <button class="btn primary" data-action="cancel">${esc(t(l, 'cancelPayment'))}</button>
        <button class="btn" data-action="pay-anyway" id="pay-anyway" disabled>${esc(t(l, 'payAnywayCount', 5))}</button>
      </div>
    </section>`;
  },

  hold() {
    const hd = state.hold, h = state.helper, l = lang();
    const st = holdStatus(hd, state.phone, Date.now(), state.speed);
    const ready = st.phase === 'ready';
    return `<section class="screen hold">
      ${topbarBack('home', 'home', ' style="color:inherit"')}
      <div>
        <p class="hold-title" lang="${LANGS[l].tag}">${ready ? esc(t(l, 'holdReadyTitle')) : esc(holdTitleText(l))}</p>
        <p class="hold-sub">${ready ? esc(t(l, 'holdReadySub')) : esc(t(l, 'holdSub', showINR(hd.amount), hd.name))}</p>
      </div>
      <div class="clock" aria-live="off">
        <span class="digits" id="clock-digits">${clockDigits(st)}</span>
        <span class="what" id="clock-what">${clockWhat(st)}</span>
      </div>
      <div class="card">
        <h2>${esc(t(l, 'whyStopped'))}</h2>
        ${reasonList(hd.reasons)}
      </div>
      <button class="btn" data-action="speak-hold">${icons.speaker}${esc(t(l, 'hearWhy'))}</button>
      <p class="small" id="voice-msg" style="color:inherit" hidden></p>
      <div class="stack">
        ${ready ? `<button class="btn go" data-action="release-timer">${esc(t(l, 'continueToPay'))}</button>` : ''}
        <button class="btn primary" data-action="cancel">${esc(t(l, 'cancelPayment'))}</button>
        ${ready ? '' : `<button class="btn" data-action="ask-helper">${esc(t(l, 'askHelper', h.name))}</button>`}
      </div>
      ${ready ? '' : `<form class="stack" id="code-form">
        <label for="code"><b>${esc(t(l, 'gotCode', h.name))}</b></label>
        <div class="code-entry"><input id="code" inputmode="numeric" maxlength="6" autocomplete="one-time-code" placeholder="000000" ${state.codeTries >= 3 ? 'disabled' : ''}><button class="btn primary" type="submit" ${state.codeTries >= 3 ? 'disabled' : ''}>${esc(t(l, 'release'))}</button></div>
        <p class="error" id="code-error" ${state.codeTries ? '' : 'hidden'}>${state.codeTries >= 3 ? esc(t(l, 'tooManyWrongCodes', h.name)) : esc(t(l, 'wrongCode', h.name))}</p>
      </form>`}
      <button class="btn quiet" data-action="helper-demo">${esc(t(l, 'seeHelperDemo', h.name))}</button>
    </section>`;
  },

  block() {
    const l = lang();
    return `<section class="screen block">
      <div class="topbar"><span></span>${langSwitch()}</div>
      <h1 style="font-size:38px">${esc(t(l, 'blockTitle'))}</h1>
      <p class="hold-sub">${esc(t(l, 'blockSub'))}</p>
      <p>${esc(t(l, 'blockAsked', state.draft.name, state.draft.vpa, state.draft.amount ? showINR(state.draft.amount) : ''))}</p>
      <button class="btn" data-action="speak-block">${icons.speaker}${esc(t(l, 'hearThis'))}</button>
      <p class="small" id="voice-msg" style="color:inherit;opacity:.9" hidden></p>
      <div class="stack push">
        <button class="btn primary" data-action="cancel">${esc(t(l, 'doNotPay'))}</button>
        <button class="btn" data-action="intent" data-intent="pay">${esc(t(l, 'madeMistakePaying'))}</button>
      </div>
    </section>`;
  },

  pay() {
    const l = lang();
    const p = state.released;
    const link = buildUpiLink(p);
    const viaText = p.via === 'helper' ? t(l, 'viaHelper', state.helper.name)
      : p.via === 'timer' ? t(l, 'viaTimer')
      : p.via === 'check' ? t(l, 'viaCheck')
      : t(l, 'viaClear');
    return `<section class="screen">
      ${topbarBack()}
      <div><h1>${esc(t(l, 'readyToPay'))}</h1><p class="amount-big">${showINR(p.amount)}</p><p class="payee">${esc(p.name)} · ${esc(p.vpa)}</p></div>
      <p class="lede">${esc(viaText)} ${esc(t(l, 'upiAppNote'))}</p>
      <div class="stack push">
        <a class="btn go" href="${esc(link)}" data-action="opened-upi">${esc(t(l, 'openUpiApp'))}</a>
        <p class="small">${esc(t(l, 'desktopLinkNote'))}</p>
        <button class="btn quiet" data-action="cancel">${esc(t(l, 'cancel'))}</button>
      </div>
    </section>`;
  },

  paid() {
    const l = lang();
    return `<section class="screen done">
      <div class="topbar"><span></span>${langSwitch()}</div>
      <div class="mark">${icons.tick}</div>
      <h1>${esc(t(l, 'paidTitle'))}</h1>
      <p class="lede">${esc(t(l, 'paidLede', state.released.name))}</p>
      <div class="stack push">
        <button class="btn primary" data-action="paid-yes">${esc(t(l, 'paidYes'))}</button>
        <button class="btn" data-action="home">${esc(t(l, 'paidNo'))}</button>
      </div>
    </section>`;
  },

  cancelled() {
    const l = lang();
    return `<section class="screen done">
      <div class="topbar"><span></span>${langSwitch()}</div>
      <div class="mark neutral">${icons.tick}</div>
      <h1>${esc(t(l, 'cancelledTitle'))}</h1>
      <p class="lede">${esc(t(l, 'cancelledLede'))}</p>
      <div class="helpline">
        <h2>${esc(t(l, 'helplineTitle'))}</h2>
        <p>${t(l, 'helplineHtml')}</p>
      </div>
      <button class="btn primary push" data-action="home">${esc(t(l, 'done'))}</button>
    </section>`;
  },

  pair() {
    const l = lang();
    const h = state.helper;
    const link = `${baseUrl()}#pair=${encodePayload({ s: h.secret, n: state.user.name })}`;
    return `<section class="screen">
      ${topbarBack()}
      <h1>${esc(t(l, 'pairHelperPhone', h.name))}</h1>
      <p class="lede">${esc(t(l, 'pairLede', h.name))}</p>
      <div class="qr-box"><img src="${qrDataUrl(link, 4)}" alt="${esc(t(l, 'pairAlt'))}"></div>
      <p class="small">${esc(t(l, 'pairWarn'))}</p>
    </section>`;
  },
};

function reasonList(reasons) {
  const l = lang();
  return `<ul class="reasons">${reasons.map((r) => `<li><span class="pts">+${r.points}</span><span>${esc(reasonText(r, l))}</span></li>`).join('')}</ul>`;
}

function clockDigits(st) {
  if (st.phase === 'waiting-call') return mmss(Date.now() - (state.phone.call.startedAt || Date.now()));
  return mmss(st.remainingMs);
}
function clockWhat(st) {
  const l = lang();
  if (st.phase === 'waiting-call') {
    const kind = state.phone.call.kind === 'internet' ? t(l, 'callKindInternet') : t(l, 'callKindUnknown');
    return t(l, 'clockWaiting', kind, state.hold.minutes);
  }
  if (st.phase === 'countdown') return t(l, 'clockCountdown', state.speed > 1);
  return t(l, 'clockReady');
}

/* ---------- The trusted person's phone ---------- */

async function renderHelper(req, secret, elderName, demo) {
  const phone = $('#phone');
  const l = lang();
  phone.lang = LANGS[l].tag;
  const ok = Boolean(secret);
  const callKind = req.callKind === 'internet' ? t(l, 'callKindInternet') : t(l, 'callKindUnknown');
  phone.innerHTML = `<section class="screen helper">
    ${demo ? `<button class="back" data-action="open-hold">${esc(t(l, 'helperBack', elderName))}</button>` : ''}
    <div class="wordmark">Thehro<small>${ok ? esc(t(l, 'helperPaired', elderName)) : esc(t(l, 'helperNotPaired'))}</small></div>
    <h1>${esc(t(l, 'helperStopped', elderName))}</h1>
    <div>
      <div class="fact"><span>${esc(t(l, 'helperAmount'))}</span><b>${showINR(req.amount)}</b></div>
      <div class="fact"><span>${esc(t(l, 'helperTo'))}</span><b>${esc(req.name)}<br>${esc(req.vpa)}</b></div>
      <div class="fact"><span>${esc(t(l, 'helperDuring'))}</span><b>${req.callMins ? esc(t(l, 'helperDuringCall', req.callMins, callKind)) : esc(t(l, 'helperDuringNone'))}</b></div>
      <div class="fact"><span>${esc(t(l, 'helperPaidBefore'))}</span><b>${req.newPayee ? esc(t(l, 'helperNever')) : esc(t(l, 'helperYes'))}</b></div>
    </div>
    <p>${t(l, 'helperWarnHtml', esc(elderName))}</p>
    ${ok ? `<label class="check" style="font-size:17px"><input type="checkbox" id="spoke"> ${esc(t(l, 'helperSpoke', elderName))}</label>
    <button class="btn primary" id="show-code" disabled>${esc(t(l, 'helperShowCode'))}</button>
    <div id="code-slot"></div>` : `<p class="error">${esc(t(l, 'helperCannotMake', elderName))}</p>`}
    <button class="btn quiet push" id="tell-cancel">${esc(t(l, 'helperAskCancel', elderName))}</button>
  </section>`;
  const spoke = $('#spoke');
  if (spoke) {
    spoke.addEventListener('change', () => { $('#show-code').disabled = !spoke.checked; });
    $('#show-code').addEventListener('click', async () => {
      const code = await releaseCode(secret, req);
      $('#code-slot').innerHTML = `<p class="release-code" aria-label="Release code">${code.slice(0, 3)} ${code.slice(3)}</p><p class="hint">${esc(t(l, 'helperCodeHint', elderName))}</p>`;
    });
  }
  $('#tell-cancel').addEventListener('click', () => {
    $('#tell-cancel').textContent = t(l, 'helperTellCancel', elderName);
  });
}

/* ---------- Rendering and actions ---------- */

function render() {
  stopCamera();
  const phone = $('#phone');
  phone.lang = LANGS[lang()].tag;
  phone.innerHTML = screens[state.screen]();
  lastPhase = state.hold ? holdStatus(state.hold, state.phone, Date.now(), state.speed).phase : null;
  if (state.screen === 'scan') startCamera();
  if (state.screen === 'check') startPayAnywayCountdown();
  const first = phone.querySelector('h1');
  if (first) first.setAttribute('tabindex', '-1');
  save();
}

function go(screen) { state.screen = screen; render(); window.scrollTo(0, 0); }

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
  if (r.level === 'block') return go('block');
  if (r.level === 'clear') return release('clear');
  if (r.level === 'check') return go('check');
  const mins = callMinutes(state.phone, Date.now());
  state.hold = tickHold({
    id: newRequestId(), vpa: d.vpa, name: d.name, amount: d.amount, minutes: r.holdMinutes,
    clockStartedAt: null, reasons: r.reasons, callKind: state.phone.call.kind, callMins: mins,
    newPayee: !isKnownPayee(d.vpa, state.history), createdAt: Date.now(),
  }, state.phone, Date.now());
  state.codeTries = 0;
  go('hold');
  sayHold(false);
}

function release(via) {
  const src = state.hold || state.draft;
  state.released = { vpa: src.vpa, name: src.name, amount: src.amount, via };
  state.hold = null;
  go('pay');
}

function speakWithFeedback(text, showFailure = true) {
  const l = lang();
  const res = speak(text, l);
  const el = $('#voice-msg');
  if (!el) return;
  if (res.ok) { el.hidden = true; el.textContent = ''; return; }
  if (showFailure) {
    el.textContent = res.why?.includes('cannot speak') ? t(l, 'noBrowserTts') : t(l, 'noTtsVoice', LANGS[l].label);
    el.hidden = false;
  }
}

function sayHold(showFailure = true) {
  const hd = state.hold;
  if (!hd) return;
  const l = lang();
  const callKind = suspiciousCallLive(state.phone) ? state.phone.call.kind : 'ended';
  speakWithFeedback(holdScript(l, { name: state.user.name, amount: hd.amount, helper: state.helper.name, minutes: hd.minutes, callKind }), showFailure);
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
  const l = lang();
  let left = 5;
  payAnywayTimer = setInterval(() => {
    const b = $('#pay-anyway');
    if (!b) return clearInterval(payAnywayTimer);
    left--;
    if (left <= 0) { b.disabled = false; b.textContent = t(lang(), 'payAnyway'); clearInterval(payAnywayTimer); }
    else b.textContent = t(lang(), 'payAnywayCount', left);
  }, 1000);
  speakWithFeedback(checkScript(l, { name: state.user.name, amount: state.draft.amount }), false);
}

document.addEventListener('click', (e) => {
  const el = e.target.closest('[data-action]');
  if (!el || !$('#phone').contains(el)) return;
  const a = el.dataset.action;
  if (a !== 'opened-upi') e.preventDefault();
  switch (a) {
    case 'home': return go('home');
    case 'scan': return go('scan');
    case 'manual': return go('manual');
    case 'pair': return go('pair');
    case 'open-hold': return go(state.hold ? 'hold' : 'home');
    case 'lang':
      state.user.lang = normalizeLang(el.dataset.lang);
      render();
      if (state.screen === 'hold') sayHold(false);
      return;
    case 'sample': return startPayment(parseUpi(SAMPLES[Number(el.dataset.i)].link), true);
    case 'pay-known': { const p = state.history.find((h) => h.vpa === el.dataset.vpa); return startPayment({ vpa: p.vpa, name: p.name }); }
    case 'intent':
      state.draft.intent = el.dataset.intent;
      if (el.dataset.intent === 'receive') return runCheck();
      return go('amount');
    case 'cancel': state.hold = null; state.draft = null; globalThis.speechSynthesis?.cancel(); return go('cancelled');
    case 'pay-anyway': return release('check');
    case 'release-timer': return release('timer');
    case 'ask-helper': return askHelper();
    case 'helper-demo': return renderHelper(helperRequest(), state.helper.secret, state.user.name, true);
    case 'speak-hold': return sayHold(true);
    case 'speak-check': return speakWithFeedback(checkScript(lang(), { name: state.user.name, amount: state.draft.amount }), true);
    case 'speak-block': return speakWithFeedback(blockScript(lang(), { name: state.user.name }), true);
    case 'opened-upi': setTimeout(() => go('paid'), 400); return;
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
  if (f.id === 'manual-form') {
    const vpa = f.elements.namedItem('vpa').value.trim().toLowerCase();
    if (!isVpa(vpa)) { $('#manual-error').hidden = false; return; }
    const known = state.history.find((h) => h.vpa === vpa);
    return startPayment({ vpa, name: known ? known.name : vpa });
  }
  if (f.id === 'amount-form') {
    const amount = Number(String($('#amt').value).replace(/[^\d.]/g, ''));
    if (!(amount > 0) || amount > 100000) { $('#amt').setCustomValidity(t(lang(), 'amountInvalid')); $('#amt').reportValidity(); $('#amt').setCustomValidity(''); return; }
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
  if (!navigator.mediaDevices?.getUserMedia) { msg.textContent = t(lang(), 'noCamera'); return; }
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
      if (p) { stopCamera(); startPayment(p, true); } else if (msg) msg.textContent = t(lang(), 'notUpiQr');
    }, 350) };
  } catch {
    msg.textContent = t(lang(), 'cameraBlocked');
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
  document.querySelectorAll('[data-preset]').forEach((b) => b.addEventListener('click', () => applyPreset(b.dataset.preset)));
  document.querySelectorAll('input[name="call"]').forEach((r) => r.addEventListener('change', () => setCall(r.value, 0)));
  document.querySelectorAll('[data-call-shift]').forEach((b) => b.addEventListener('click', () => {
    if (state.phone.call.kind === 'none') return;
    state.phone.call.startedAt = Math.min(Date.now(), state.phone.call.startedAt - Number(b.dataset.callShift) * MIN);
    syncPanel();
  }));
  document.querySelectorAll('input[name="speed"]').forEach((r) => r.addEventListener('change', () => { state.speed = Number(r.value); save(); }));
  $('#screen-rec').addEventListener('change', (e) => { state.phone.screenRecorded = e.target.checked; save(); });
  $('#remote-app').addEventListener('change', (e) => { state.phone.remoteApp = e.target.checked ? 'AnyDesk' : null; save(); });
  let t;
  $('#message').addEventListener('input', (e) => { clearTimeout(t); t = setTimeout(() => setMessage(e.target.value), 200); });
  $('#reset').addEventListener('click', () => { localStorage.removeItem(STORE); state = freshState(); syncPanel(); go('home'); });
  $('#situation-toggle').addEventListener('click', () => {
    const open = $('#situation').classList.toggle('open');
    $('#situation-toggle').setAttribute('aria-expanded', String(open));
  });
}

/* ---------- The clock ---------- */

setInterval(() => {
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
  syncPanel();
  render();
  if ('serviceWorker' in navigator && location.protocol === 'https:') navigator.serviceWorker.register('sw.js').catch(() => {});
}

boot();
