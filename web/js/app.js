import { assess, tickHold, holdStatus, callMinutes, suspiciousCallLive, isKnownPayee, RECENT_CALL_MINUTES, REPORTS_CONFIRMED, storyActive, storyRisk, storyLevel } from './risk.js';
import { parseUpi, buildUpiLink, isVpa, showINR, formatINR } from './upi.js';
import { newSecret, newRequestId, releaseCode, checkCode, encodePayload, decodePayload, fromB64url, toB64url } from './release.js';
import { model, predict } from './classifier.js';
import { LANGS, holdScript, blockScript, checkScript, speak } from './voice.js';
import { normalizeLang, t, screenTitle, holdTitleText, reasonText } from './i18n.js';
import qrcode from '../vendor/qrcode.mjs';
import { append, verify } from './record.js';

const MIN = 60000;
const STORE = 'thehro-v1';
const HELPER_STORE = 'thehro-helper-v1';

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
    mode: null,
    helper: { name: 'Priya', relation: 'daughter', secret: newSecret() },
    history: [],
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
let previousStateBeforeDemo = null;
let linkBeforeDemo = null;

// Signed in with the phone: the key this browser made, and what the phone told us when it scanned it.
const LINK_STORE = 'thehro-link-v1';
const FEED_STORE = 'thehro-phone-feed-v1';
// The phone only accepts codes that start with this address, whichever copy of the site made them.
const LINK_PREFIX = 'https://affan-cybersecuritist.github.io/thehro/#link=';
let link = (() => { try { return JSON.parse(localStorage.getItem(LINK_STORE)); } catch { return null; } })();
let phoneFeed = (() => { try { return (link && JSON.parse(localStorage.getItem(FEED_STORE))) || []; } catch { return []; } })();
let linkKey = null;
let camera = null;
let lastPhase = null;

function load() {
  try {
    const saved = JSON.parse(localStorage.getItem(STORE));
    if (saved && saved.user) {
      saved.user.lang = normalizeLang(saved.user.lang);
      if (saved.mode == null && saved.signedIn) saved.mode = 'browser';
      if (saved.mode === 'browser') saved.speed = 1; // older saves kept the demo's minute-per-second clock
      return saved;
    }
  } catch { /* first visit */ }
  return freshState();
}
function save() {
  if (state.mode === 'demo') return;
  localStorage.setItem(STORE, JSON.stringify(state));
}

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

const lang = () => normalizeLang(state.user.lang);
let activeHelper = null;

function langSwitch() {
  const cur = lang();
  return `<div class="lang" role="group" aria-label="${esc(t(cur, 'langGroupLabel'))}">${Object.entries(LANGS)
    .map(([k, v]) => `<button type="button" data-action="lang" data-lang="${k}" aria-pressed="${cur === k}">${v.label}</button>`)
    .join('')}</div>`;
}

function initials(name) {
  return name.replace(/\(.*?\)/g, '').trim().split(/\s+/).slice(0, 2).map((w) => w[0]).join('').toUpperCase();
}

const back = (to = 'home', label = t(lang(), 'back')) => `<button class="back" data-action="${to}">${icons.chevron}${esc(label)}</button>`;

// The home screen's status card, like a scam-call alert: what Thehro can see right now.
function watchState() {
  const l = lang();
  const ph = state.phone;
  const live = suspiciousCallLive(ph);
  const names = { unknown: t(l, 'watchCallUnknown'), internet: t(l, 'watchCallInternet'), contact: t(l, 'watchCallContact') };
  let cls = 'ok', title = t(l, 'watchOkTitle'), text = t(l, 'watchOkText');
  if (live) { cls = 'warn'; title = t(l, 'watchWarnTitle'); text = t(l, 'watchWarnText', names[ph.call.kind]); }
  else if (ph.call.kind === 'contact') text = t(l, 'watchContactText', names.contact);
  // Signed in: the phone's latest warning from the last hour outranks a quiet browser.
  const recent = link && !live ? phoneFeed.find((e) => e.warning && Date.now() - e.at < 60 * MIN) : null;
  if (recent) { cls = 'warn'; title = t(l, 'watchPhoneTitle'); text = esc(t(l, 'watchPhoneText', recent.title, ago(recent.at))); }
  if (ph.screenRecorded || ph.remoteApp) {
    cls = 'warn';
    if (!live) title = t(l, 'watchScreenTitle');
    text += ph.screenRecorded ? t(l, 'watchScreenShared') : t(l, 'watchRemoteApp', esc(ph.remoteApp));
  }
  const chip = ph.call.kind !== 'none' ? `<span class="live-chip ${live ? 'hot' : ''}"><i></i><span id="watch-timer">${mmss(Date.now() - ph.call.startedAt)}</span></span>` : '';
  return { cls, html: `<span class="watch-icon">${cls === 'warn' ? icons.phone : icons.shield}</span><div class="watch-text"><b>${esc(title)}</b><span>${text}</span></div>${chip}` };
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
  const l = lang();
  const pct = Math.min(100, Math.max(0, score));
  const words = t(l, 'riskWords');
  return `<div class="meter lvl-${level}" role="img" aria-label="${esc(t(l, 'riskAria', pct, words[level]))}">
    <div class="meter-top"><b>${esc(words[level])}</b><span>${pct} / 100</span></div>
    <div class="meter-bar"><div class="meter-fill" style="--to:${pct}%"></div><i style="left:30%"></i><i style="left:60%"></i></div>
    <div class="meter-scale"><span>${esc(t(l, 'scaleClear'))}</span><span>${esc(t(l, 'scaleCheck'))}</span><span>${esc(t(l, 'scaleHold'))}</span></div>
  </div>`;
}

const NAV = { home: 'home', scan: 'scan', intent: 'scan', manual: 'scan', amount: 'scan', check: 'scan', record: 'record', settings: 'settings', pair: 'settings', helper: 'settings', link: 'settings' };
const APK = 'https://github.com/Affan-cybersecuritist/thehro/releases/latest/download/thehro.apk';
let resetArmed = false;
// The welcome screen's clock: a scam call 52 minutes in, still running, so the wait never starts.
const HERO_CALL_FROM = Date.now() - 52 * MIN;

function ago(at) {
  const l = lang();
  const mins = Math.floor((Date.now() - at) / 60000);
  if (mins < 1) return t(l, 'justNow');
  if (mins < 60) return t(l, 'minAgo', mins);
  if (mins < 24 * 60) return t(l, 'hrAgo', Math.floor(mins / 60));
  return new Date(at).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' });
}

// Same card as the phone's "Live activity": newest first, red for a held or blocked payment.
const KIND_ICON = { call: '☎', whatsapp: 'W', sms: '✉', payment: '₹', message: '✉' };

// Browser payments and the phone's calls, payments and warnings, newest first, in one shape.
function feedItems() {
  const l = lang();
  const labels = t(l, 'recordEvents');
  const mine = (state.ledger || []).map((e) => ({ at: e.at, warning: e.event === 'held' || e.event === 'blocked', icon: '₹', title: labels[e.event] || e.event, sub: t(l, 'toPayee', showINR(e.amount), e.vpa) }));
  const phone = link ? phoneFeed.map((e) => ({ at: e.at, warning: !!e.warning, icon: KIND_ICON[e.kind] || '•', title: e.title, sub: e.detail, fromPhone: true })) : [];
  return [...mine, ...phone].sort((a, b) => b.at - a.at);
}

function activityCard(events, seeAll, title, empty) {
  const l = lang();
  const items = events.map((e) => `<li class="act-row${e.warning ? ' warn' : ''}"><span class="act-icon">${esc(e.icon)}</span><span class="act-text"><b>${esc(e.title)}</b><span>${esc(e.sub)}</span></span><small>${esc(ago(e.at))}</small></li>`).join('');
  return `<section class="panel act-card">
    <div class="act-head"><h2><i></i>${esc(title || t(l, 'liveActivity'))}</h2>${seeAll && events.length ? `<button class="link" data-action="record">${esc(t(l, 'seeAll'))}</button>` : ''}</div>
    ${items ? `<ul class="act-list">${items}</ul>` : `<p class="hint">${esc(empty || t(l, 'activityEmpty'))}</p>`}
    ${seeAll && !events.length ? `<button class="link" data-action="record">${esc(t(l, 'recordLink', 0))}</button>` : ''}
  </section>`;
}

function setCaption(key) {
  const el = $('#caption');
  if (!el) return;
  const c = t(lang(), 'captions');
  el.textContent = (state.mode === 'demo' && c[`demo:${key}`]) || c[key] || c[key.split(':')[0]] || '';
}

// Top bar title, language buttons, sidebar/bottom-nav labels, and active menu follow the screen and language.
function updateChrome(screen) {
  const l = lang();
  const titleEl = $('#appbar-title');
  if (titleEl) titleEl.textContent = screenTitle(l, screen, state.helper.name);
  const tools = $('#appbar-tools');
  if (tools) tools.innerHTML = langSwitch();
  document.querySelectorAll('[data-i18n]').forEach((el) => { const [k, sub] = el.dataset.i18n.split('.'); const v = t(l, k); el.textContent = sub ? v[sub] : v; });
  document.querySelectorAll('[data-i18n-ph]').forEach((el) => { el.placeholder = t(l, el.dataset.i18nPh); });
  document.querySelectorAll('[data-nav]').forEach((b) => b.classList.toggle('active', b.dataset.nav === NAV[screen]));
  const app = $('#app');
  if (app) app.dataset.screen = screen;
}

let recordCheck = null;

async function logEvent(event, src, note) {
  if (!src || state.mode === 'demo') return;
  state.ledger = await append(state.ledger || [], { event, vpa: src.vpa, amount: src.amount, note });
  save();
}

const screens = {
  login() {
    const cur = lang();
    return `<section class="screen sheet welcome">
      <div class="sheet-card welcome-card">
        <div class="hero">
          <div class="hero-text">
            <img src="icons/icon.svg" alt="" width="48" height="48">
            <h1>${esc(t(cur, 'pathTitle'))}</h1>
            <p>${esc(t(cur, 'pathLede'))}</p>
          </div>
          <div class="hero-clock" aria-hidden="true">
            <svg viewBox="0 0 120 120"><circle class="hc-track" cx="60" cy="60" r="52"/><circle class="hc-bar" cx="60" cy="60" r="52"/></svg>
            <div><i></i><b id="hero-clock">${mmss(Date.now() - HERO_CALL_FROM)}</b><small>${esc(t(cur, 'heroClock'))}</small></div>
          </div>
          <ul class="hero-duo">
            <li><span>${icons.clock}</span><div><s>${esc(t(cur, 'heroHurry'))}</s><b>${esc(t(cur, 'heroHurrySub'))}</b></div></li>
            <li><span>${icons.key}</span><div><s>${esc(t(cur, 'heroSecrecy'))}</s><b>${esc(t(cur, 'heroSecrecySub'))}</b></div></li>
          </ul>
        </div>
        <button class="btn primary big-cta" type="button" data-action="enter-demo"><svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M8 5v14l11-7z"/></svg><span>${esc(t(cur, 'pathDemo'))}<small>${esc(t(cur, 'pathDemoNote'))}</small></span></button>
        <div class="alt-paths">
          <button class="btn quiet" type="button" data-action="sign-in-phone">${esc(t(cur, 'pathPhone'))}</button>
          <button class="btn quiet" type="button" data-action="enter-browser">${esc(t(cur, 'pathBrowser'))}</button>
        </div>
        <div class="welcome-foot">
          <details class="path-help">
            <summary>${esc(t(cur, 'pathHow'))}</summary>
            <ol><li>${esc(t(cur, 'pathStep1'))}</li><li>${esc(t(cur, 'pathStep2'))}</li><li>${esc(t(cur, 'pathStep3'))}</li></ol>
          </details>
          <a class="link" href="${APK}">${esc(t(cur, 'pathAndroid'))} ↓</a>
        </div>
      </div>
    </section>`;
  },

  link() {
    const l = lang();
    if (!linkKey) linkKey = newSecret();
    return `<section class="screen sheet">
      <div class="sheet-card link-card">
        <h1>${esc(t(l, 'linkTitle'))}</h1>
        <div class="link-grid">
          <img class="link-qr" src="${qrDataUrl(LINK_PREFIX + linkKey, 5)}" alt="${esc(t(l, 'linkTitle'))}" width="220" height="220">
          <ol class="link-steps"><li>${esc(t(l, 'linkStep1'))}</li><li>${esc(t(l, 'linkStep2'))}</li><li>${esc(t(l, 'linkStep3'))}</li></ol>
        </div>
        <p class="hint" role="status"><span class="spinner" aria-hidden="true"></span> ${esc(t(l, 'linkWaiting'))}</p>
        <p class="small">${esc(t(l, 'linkSafety'))}</p>
        <div class="stack">
          <a class="btn quiet" href="${APK}">${esc(t(l, 'linkNoApp'))}</a>
          <button class="btn quiet" type="button" data-action="link-back">${esc(t(l, 'linkBack'))}</button>
        </div>
      </div>
    </section>`;
  },

  record() {
    const l = lang();
    const log = state.ledger || [];
    const labels = t(l, 'recordEvents');
    const rows = log.slice().reverse().map((e) => `<li class="rec-row"><div><b>${esc(labels[e.event] || e.event)}</b><span>${esc(t(l, 'toPayee', showINR(e.amount), e.vpa))}${e.note ? `, ${esc(e.note)}` : ''}</span><small>${new Date(e.at).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' })}</small></div><code title="${e.hash}">#${e.i + 1} ${e.hash.slice(0, 10)}</code></li>`).join('');
    let msgText = '';
    if (recordCheck) {
      msgText = recordCheck.kind === 'match' ? t(l, 'recordMatch', recordCheck.n)
        : recordCheck.kind === 'broken' ? t(l, 'recordBroken', recordCheck.n)
        : t(l, 'recordTamperResult', recordCheck.was, recordCheck.now, recordCheck.badAt);
    }
    const msg = recordCheck ? `<p class="rec-check ${recordCheck.ok ? 'good' : 'bad'}" role="status">${esc(msgText)}</p>` : '';
    return `<section class="screen home">
      <div class="hello"><h1>${esc(t(l, 'navActivity'))}</h1><p class="lede">${esc(t(l, 'activitySub'))}</p></div>
      <div class="home-grid even"><div class="col">${activityCard(feedItems(), false)}</div>
      <div class="col">
      ${link ? activityCard(feedItems().filter((e) => e.fromPhone && e.icon === '₹'), false, t(l, 'phonePayments'), t(l, 'phonePaymentsEmpty')) : ''}
      <section class="panel">
        <div class="panel-title"><h2>${esc(t(l, 'recordTitle'))}</h2><span>${esc(t(l, 'recordLede'))}</span></div>
        ${log.length ? `<ol class="rec-list">${rows}</ol>` : `<p class="hint">${esc(t(l, 'recordEmpty'))}</p>`}
        ${msg}
        <div class="stack">
          <button class="btn quiet" data-action="verify-record"${log.length ? '' : ' disabled'}>${esc(t(l, 'recordCheckBtn'))}</button>
          <button class="btn quiet" data-action="tamper-record"${log.length ? '' : ' disabled'}>${esc(t(l, 'recordTamperBtn'))}</button>
        </div>
      </section></div></div>
    </section>`;
  },

  home() {
    const l = lang();
    const h = state.helper;
    const log = (state.ledger || []).slice().reverse();
    const today = log.filter((e) => new Date(e.at).toDateString() === new Date().toDateString());
    const pending = state.hold ? `<button class="pending" data-action="open-hold"><span class="pending-icon">${icons.pause}</span><span><b>${esc(t(l, 'pendingHoldTitle', showINR(state.hold.amount), state.hold.name))}</b><span>${esc(t(l, 'pendingHoldSub'))}</span></span>${icons.chevron}</button>` : '';
    const demo = state.mode === 'demo';
    // In the browser, calls and messages come only from the demo panel: say so when it is in use.
    const simCall = !link && (demo || state.phone.call.kind !== 'none');
    const simMsg = !link && (demo || !!state.phone.message);
    const isToday = (at) => new Date(at).toDateString() === new Date().toDateString();
    const phoneToday = link ? phoneFeed.filter((e) => isToday(e.at)) : [];
    const row = (label, value, on, action) => `<${action ? `button data-action="${action}"` : 'div'} class="mon-row"><span><i class="${on ? 'on' : 'off'}"></i>${esc(label)}</span><b class="${on ? 'on' : 'off'}">${esc(value)}</b></${action ? 'button' : 'div'}>`;
    const stat = (n, label) => `<div><b>${n}</b><span>${esc(label)}</span></div>`;
    // One payment is one entry: a hold's later release or cancel is the same payment, not another one.
    const isPayment = (e) => e.event === 'held' || e.event === 'blocked' || (e.event === 'released' && e.note === 'after the check');
    return `<section class="screen home">
      ${pending}
      <div class="hello"><h1>${esc(t(l, 'namaste', state.user.name))}</h1></div>
      <div class="home-grid"><div class="col">
      <div class="shield-card">
        ${watchCard()}
        <small>${esc(t(l, 'checkedToday'))}</small>
        <div class="stats">${link
          ? stat(phoneToday.filter((e) => e.kind === 'call').length, t(l, 'statCalls')) + stat(phoneToday.filter((e) => e.kind === 'payment' && e.warning).length + today.filter((e) => e.event === 'held').length, t(l, 'statHeld')) + stat(phoneToday.filter((e) => e.warning).length + today.filter((e) => e.event === 'held' || e.event === 'blocked').length, t(l, 'statWarnings'))
          : stat(today.filter(isPayment).length, t(l, 'statPayments')) + stat(today.filter((e) => e.event === 'held').length, t(l, 'statHeld')) + stat(today.filter((e) => e.event === 'held' || e.event === 'blocked').length, t(l, 'statWarnings'))}</div>
        ${link ? row(t(l, 'rowCalls'), t(l, link.calls ? 'rowOnPhone' : 'rowOffPhone'), link.calls, 'settings')
          : row(t(l, 'rowCalls'), simCall ? t(l, 'rowSimulated') : t(l, 'rowAndroidOnly'), simCall, simCall ? 'open-panel' : 'sign-in-phone')}
        ${link ? row(t(l, 'rowMessages'), t(l, link.messages ? 'rowOnPhone' : 'rowOffPhone'), link.messages, 'settings')
          : row(t(l, 'rowMessages'), simMsg ? t(l, 'rowSimulated') : t(l, 'rowAndroidOnly'), simMsg, simMsg ? 'open-panel' : 'sign-in-phone')}
        ${link ? row(t(l, 'rowTrusted'), link.trusted || t(l, 'rowNotChosen'), !!link.trusted, 'settings') : row(t(l, 'rowTrusted'), h.name, true, 'pair')}
      </div>
      ${storyCard()}
      ${nativeSetup()}
      <div class="quick">
        <button class="qa" data-action="scan"><span class="qa-icon">${icons.scan}</span><span><b>${esc(t(l, 'qaScan'))}</b><small>${esc(t(l, 'qaScanSub'))}</small></span></button>
        <div class="qa-side">
          <button class="sa" data-action="manual"><span>₹</span>${esc(t(l, 'navManual'))}</button>
          ${link ? `<button class="sa" data-action="record"><span>☎</span>${esc(t(l, 'navActivity'))}</button>` : `<button class="sa" data-action="pair"><span>${esc(h.name[0])}</span>${esc(t(l, 'rowTrusted'))}</button>`}
        </div>
      </div>
      </div><div class="col">
      ${activityCard(feedItems().slice(0, 4), true)}
      ${state.history.length ? `<section class="panel">
        <div class="panel-title"><h2>${esc(t(l, 'peoplePaid'))}</h2><span>${esc(t(l, 'peoplePaidSub'))}</span></div>
        <div class="list">${state.history.slice(0, 5).map((p, i) => `
          <button class="row" data-action="pay-known" data-vpa="${esc(p.vpa)}"><span class="avatar a${i % 4}" aria-hidden="true">${esc(initials(p.name))}</span><span class="who"><b>${esc(p.name)}</b><span>${esc(p.vpa)}</span></span><span class="last">${esc(t(l, 'lastPaid', showINR(p.amount)))}</span></button>`).join('')}
        </div>
      </section>` : ''}
      <section class="panel how">
        <h2>${esc(t(l, 'howTitle'))}</h2>
        <ul>
          <li><span class="how-icon">${icons.phone}</span><span>${esc(t(l, 'how1'))}</span></li>
          <li><span class="how-icon">${icons.clock}</span><span>${esc(t(l, 'how2'))}</span></li>
          <li><span class="how-icon">${icons.key}</span><span>${esc(t(l, 'how3', link ? (link.trusted || t(l, 'rowTrusted')) : h.name))}</span></li>
        </ul>
      </section>
      </div></div>
    </section>`;
  },

  settings() {
    const l = lang();
    const demo = state.mode === 'demo';
    const r = (label, value, action, href) => href
      ? `<a class="set-row" href="${href}"><span>${esc(label)}</span><b>${esc(value)} ›</b></a>`
      : `<${action ? `button data-action="${action}"` : 'div'} class="set-row"><span>${esc(label)}</span><b>${esc(value)}${action ? ' ›' : ''}</b></${action ? 'button' : 'div'}>`;
    return `<section class="screen home settings">
      <div class="hello"><h1>${esc(t(l, 'navSettings'))}</h1></div>
      <div class="home-grid even"><div class="col">
      <h3 class="set-head">${esc(t(l, 'setYou'))}</h3>
      <div class="panel">
        <label class="field"><span>${esc(t(l, 'setName'))}</span><input id="set-name" maxlength="24" value="${esc(state.user.name === 'You' ? '' : state.user.name)}" placeholder="${esc(t(l, 'setName'))}"${demo ? ' disabled' : ''}></label>
        <p class="hint">${esc(t(l, 'setNameHint'))}</p>
        <div class="set-row"><span>${esc(t(l, 'setLanguage'))}</span>${langSwitch()}</div>
      </div>
      <h3 class="set-head">${esc(t(l, 'setPhone'))}</h3>
      <div class="panel">
        ${link ? `${r(link.device || t(l, 'setPhone'), t(l, 'setSignedIn'))}<p class="hint">${esc(t(l, 'setSignOutHint'))}</p>`
          : demo ? r(t(l, 'setPhone'), t(l, 'rowSimulated')) : r(t(l, 'pathPhone'), t(l, 'setSignInVal'), 'sign-in-phone')}
        ${r(t(l, demo ? 'setExitDemo' : 'setSignOut'), '', 'sign-out')}
      </div>
      <h3 class="set-head">${esc(t(l, 'setProtection'))}</h3>
      <div class="panel">
        ${link ? r(t(l, 'rowCalls'), t(l, link.calls ? 'rowOnPhone' : 'rowOffPhone')) : r(t(l, 'rowCalls'), demo ? t(l, 'rowSimulated') : t(l, 'setCallsVal'), null, demo ? null : APK)}
        ${link ? r(t(l, 'rowMessages'), t(l, link.messages ? 'rowOnPhone' : 'rowOffPhone')) : r(t(l, 'rowMessages'), demo ? t(l, 'rowSimulated') : t(l, 'setCallsVal'), null, demo ? null : APK)}
        ${link ? '' : r(t(l, 'setDemoPanel'), t(l, 'setOpen'), 'open-panel')}
      </div>
      </div><div class="col">
      <h3 class="set-head">${esc(t(l, 'rowTrusted'))}</h3>
      <div class="panel">${link ? r(link.trusted || t(l, 'rowNotChosen'), t(l, 'setTrustedOnPhone')) : r(state.helper.name, t(l, 'pairHelperPhone', state.helper.name), 'pair')}</div>
      <h3 class="set-head">${esc(t(l, 'setApp'))}</h3>
      <div class="panel">
        ${r(t(l, 'setGetApp'), t(l, 'setGetAppVal'), null, APK)}
        ${demo ? '' : r(t(l, 'setGuided'), '', 'enter-demo')}
      </div>
      <h3 class="set-head">${esc(t(l, 'setPrivacy'))}</h3>
      <div class="panel">
        <p>✓ ${esc(t(l, 'setPriv1'))}</p><p>✓ ${esc(t(l, 'setPriv2'))}</p><p>✓ ${esc(t(l, 'setPriv3'))}</p>
      </div>
      ${demo ? '' : `<button class="btn quiet danger" data-action="reset-all">${esc(t(l, resetArmed ? 'setResetAgain' : 'setReset'))}</button>`}
      </div></div>
    </section>`;
  },

  scan() {
    const l = lang();
    const notes = t(l, 'sampleNotes');
    return `<section class="screen scan">
      <div class="screen-head">${back()}<h1>${esc(t(l, 'scanTitle'))}</h1><p class="lede">${esc(t(l, 'scanSub'))}</p></div>
      <div class="scan-grid">
        <div class="viewfinder" id="viewfinder"><span class="scanline" aria-hidden="true"></span><span id="cam-msg">${esc(t(l, 'startingCamera'))}</span></div>
        <label class="scan-file"><span aria-hidden="true">🖼</span>${esc(t(l, 'qrPhoto'))}<input type="file" accept="image/*" id="qr-file" hidden></label>
        <div>
          <h2>${esc(t(l, 'orSampleQr'))}</h2>
          <div class="samples">${SAMPLES.map((s, i) => `
            <button class="sample" data-action="sample" data-i="${i}"><img src="${qrDataUrl(s.link, 2)}" alt=""><span><b>${esc(s.label)}</b><span class="hint">${esc(notes[i] || s.note)}</span></span>${icons.chevron}</button>`).join('')}
          </div>
        </div>
      </div>
    </section>`;
  },

  intent() {
    const l = lang();
    const d = state.draft;
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <span class="sheet-icon ask">${icons.question}</span>
        <h1>${esc(t(l, 'intentTitle'))}</h1>
        <p class="lede">${t(l, 'intentLede', esc(d.name), d.amount ? showINR(d.amount) : '')}</p>
        <div class="choice">
          <button class="btn primary" data-action="intent" data-intent="pay">${esc(t(l, 'paying'))}</button>
          <button class="btn" data-action="intent" data-intent="receive">${esc(t(l, 'receiving'))}</button>
        </div>
      </div>
    </section>`;
  },

  manual() {
    const l = lang();
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <h1>${esc(t(l, 'manualTitle'))}</h1>
        <form class="stack" id="manual-form">
          <div class="field"><label for="vpa">${esc(t(l, 'upiIdLabel'))}</label><input id="vpa" name="vpa" autocomplete="off" inputmode="email" placeholder="${esc(t(l, 'upiPlaceholder'))}" required></div>
          <p class="error" id="manual-error" hidden>${esc(t(l, 'manualError'))}</p>
          <button class="btn primary" type="submit">${esc(t(l, 'next'))}</button>
        </form>
      </div>
    </section>`;
  },

  amount() {
    const l = lang();
    const d = state.draft;
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <div class="payee-head"><span class="avatar big a3" aria-hidden="true">${esc(initials(d.name))}</span><div><h1>${esc(d.name)}</h1><p class="payee">${esc(d.vpa)}</p></div></div>
        <form class="stack" id="amount-form">
          <div class="field amount-field"><label for="amt">${esc(t(l, 'amountLabel'))}</label><div class="amount-wrap"><span>₹</span><input id="amt" class="amount-input" inputmode="decimal" placeholder="0" value="${d.amount ? esc(d.amount) : ''}" required></div></div>
          <p class="hint">${esc(t(l, 'amountHint'))}</p>
          <button class="btn primary" type="submit">${esc(t(l, 'checkAndPay'))}</button>
        </form>
      </div>
    </section>`;
  },

  check() {
    const l = lang();
    const d = state.draft, r = state.result;
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <span class="sheet-icon warn">${icons.alert}</span>
        <h1>${esc(t(l, 'checkTitle'))}</h1>
        <p class="lede">${esc(t(l, 'toPayee', showINR(d.amount), d.name))}</p>
        ${riskMeter(r.score, r.level)}
        <div class="reasons-box"><h2>${esc(t(l, 'whatNoticed'))}</h2>${reasonList(r.reasons)}</div>
        <button class="btn quiet" data-action="speak-check">${icons.speaker}${esc(t(l, 'hearThis'))}</button>
        <p class="hint" id="voice-msg" hidden></p>
        <div class="choice">
          <button class="btn primary" data-action="cancel">${esc(t(l, 'cancelPayment'))}</button>
          <button class="btn wait" data-action="pay-anyway" id="pay-anyway" disabled><span class="wait-fill" aria-hidden="true"></span><span class="wait-label">${esc(t(l, 'payAnywayCount', 5))}</span></button>
        </div>
      </div>
    </section>`;
  },

  hold() {
    const hd = state.hold, h = state.helper, l = lang();
    const st = holdStatus(hd, state.phone, Date.now(), state.speed);
    const ready = st.phase === 'ready';
    const badge = st.phase === 'waiting-call' ? t(l, 'badgeWaiting') : ready ? t(l, 'badgeReady') : t(l, 'badgeCountdown');
    const title = ready ? t(l, 'holdReadyTitle') : st.phase === 'countdown' ? t(l, hd.callKind === 'none' && state.phone.call.kind === 'none' ? 'holdNoCallTitle' : 'holdCountdownTitle') : holdTitleText(l);
    return `<section class="screen hold phase-${st.phase}">
      <div class="hold-grid">
        <div class="hold-hero">
          <div class="hold-top">${back('home', t(l, 'home'))}<span class="hold-badge"><i></i>${esc(badge)}</span></div>
          <p class="hold-title" lang="${LANGS[l].tag}">${esc(title)}</p>
          <p class="hold-sub">${state.mode === 'demo' ? esc(t(l, 'demoHoldSub')) : ready ? esc(t(l, 'holdReadySub')) : esc(t(l, 'holdSub', showINR(hd.amount), hd.name))}</p>
          <div class="timer" aria-live="off">
            <svg class="ring" viewBox="0 0 120 120" aria-hidden="true"><circle class="ring-track" cx="60" cy="60" r="52"/><circle class="ring-bar" id="ring-bar" cx="60" cy="60" r="52" style="stroke-dashoffset:${ringOffset(st)}"/></svg>
            <div class="timer-inner"><span class="digits" id="clock-digits">${clockDigits(st)}</span><span class="timer-unit">${esc(st.phase === 'waiting-call' ? t(l, 'timerUnitCall') : ready ? t(l, 'timerUnitDone') : t(l, 'timerUnitLeft'))}</span></div>
          </div>
          <p class="what" id="clock-what">${esc(clockWhat(st))}</p>
          <div class="stack">
            ${ready ? `<button class="btn go" data-action="release-timer">${esc(t(l, 'continueToPay'))}</button>` : ''}
            <button class="btn primary" data-action="cancel">${esc(t(l, 'cancelPayment'))}</button>
            ${ready ? '' : `<button class="btn" data-action="ask-helper">${esc(t(l, 'askHelper', h.name))}</button>`}
          </div>
        </div>
        <div class="hold-side">
          <div class="card">
            <h2>${esc(t(l, 'whyStopped'))}</h2>
            ${riskMeter(hd.score ?? hd.reasons.reduce((s, r) => s + r.points, 0), 'hold')}
            ${reasonList(hd.reasons)}
            <button class="btn quiet hear" data-action="speak-hold">${icons.speaker}${esc(t(l, 'hearWhy'))}</button>
            <p class="hint" id="voice-msg" hidden></p>
          </div>
          ${ready ? '' : `<form class="card stack" id="code-form">
            <label for="code"><b>${esc(t(l, 'gotCode', h.name))}</b></label>
            <div class="code-entry"><input id="code" inputmode="numeric" maxlength="6" autocomplete="one-time-code" placeholder="000000" ${state.codeTries >= 3 ? 'disabled' : ''}><button class="btn primary" type="submit" ${state.codeTries >= 3 ? 'disabled' : ''}>${esc(t(l, 'release'))}</button></div>
            <p class="error" id="code-error" ${state.codeTries ? '' : 'hidden'}>${state.codeTries >= 3 ? esc(t(l, 'tooManyWrongCodes', h.name)) : esc(t(l, 'wrongCode', h.name))}</p>
          </form>`}
          <button class="btn quiet demo-link" data-action="helper-demo">${esc(t(l, 'seeHelperDemo', h.name))}</button>
        </div>
      </div>
    </section>`;
  },

  // The scammer's script is "open PhonePe", not "open Thehro". On Android Thehro puts this over Google Pay, PhonePe or a bank app.
  upipause() {
    const l = lang();
    const ph = state.phone;
    const now = Date.now();
    const live = suspiciousCallLive(ph);
    const ago = ph.recentCall ? Math.max(0, Math.floor((now - ph.recentCall.endedAt) / MIN)) : 0;
    return `<section class="screen block">
      <div class="block-card">
        <span class="sheet-icon stop">${icons.stop}</span>
        <h1>${esc(t(l, live ? 'upiHeadLive' : 'upiHeadRecent'))}</h1>
        <p class="hold-sub">${esc(t(l, 'upiBody'))}</p>
        <p class="block-who">${esc(live ? t(l, 'upiFactLive', callMinutes(ph, now)) : t(l, 'upiFactRecent', ago))}</p>
        <p class="small" style="color:inherit;opacity:.9">${esc(t(l, 'upiNever'))}</p>
        <div class="choice">
          <button class="btn primary" data-action="upi-hang-up">${esc(t(l, live ? 'upiHangUp' : 'upiLeave'))}</button>
          <button class="btn" data-action="scan">${esc(t(l, 'upiScan'))}</button>
          <button class="btn quiet" data-action="home">${esc(t(l, 'upiKnow'))}</button>
        </div>
        <p class="small" style="color:inherit;opacity:.8">${esc(t(l, 'upiAndroid'))}</p>
      </div>
    </section>`;
  },

  block() {
    const l = lang();
    return `<section class="screen block">
      <div class="block-card">
        <span class="sheet-icon stop">${icons.stop}</span>
        <h1>${esc(t(l, 'blockTitle'))}</h1>
        <p class="hold-sub">${esc(t(l, 'blockSub'))}</p>
        <p class="block-who">${esc(t(l, 'blockAsked', state.draft.name, state.draft.vpa, state.draft.amount ? showINR(state.draft.amount) : ''))}</p>
        <button class="btn" data-action="speak-block">${icons.speaker}${esc(t(l, 'hearThis'))}</button>
        <p class="small" id="voice-msg" style="color:inherit;opacity:.9" hidden></p>
        <div class="choice">
          <button class="btn primary" data-action="cancel">${esc(t(l, 'doNotPay'))}</button>
          <button class="btn" data-action="intent" data-intent="pay">${esc(t(l, 'madeMistakePaying'))}</button>
        </div>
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
    if (state.mode === 'demo') return `<section class="screen sheet done">
      <div class="sheet-card"><div class="mark">${icons.tick}</div>
        <h1>${esc(t(l, 'demoDoneTitle'))}</h1><p class="amount-big">${showINR(p.amount)}</p>
        <p class="payee">${esc(p.name)} · ${esc(p.vpa)}</p>
        <p class="lede">${esc(viaText)} ${esc(t(l, 'demoDoneNote'))}</p>
        <div class="stack"><button class="btn primary" data-action="demo-restart">${esc(t(l, 'demoReplay'))}</button><button class="btn quiet" data-action="sign-out">${esc(t(l, 'setExitDemo'))}</button></div>
      </div></section>`;
    return `<section class="screen sheet">
      <div class="sheet-card">
        ${back()}
        <span class="sheet-icon ok">${icons.shield}</span>
        <h1>${esc(t(l, 'readyToPay'))}</h1>
        <p class="amount-big">${showINR(p.amount)}</p><p class="payee">${esc(p.name)} · ${esc(p.vpa)}</p>
        <p class="lede">${esc(viaText)} ${esc(t(l, 'upiAppNote'))}</p>
        ${computer() ? `<div class="handoff">
          <img src="${qrDataUrl(link, 4)}" alt="${esc(t(l, 'contPhoneTitle'))}" width="180" height="180">
          <div><b>${esc(t(l, 'contPhoneTitle'))}</b><p class="small">${esc(t(l, 'contPhoneNote'))}</p></div>
        </div>` : ''}
        <div class="stack">
          <a class="btn ${computer() ? 'quiet' : 'go'}" href="${esc(link)}" data-action="opened-upi">${esc(t(l, 'openUpiApp'))}</a>
          ${computer() ? '' : `<p class="small">${esc(t(l, 'desktopLinkNote'))}</p>`}
          <button class="btn quiet" data-action="cancel">${esc(t(l, 'cancel'))}</button>
        </div>
      </div>
    </section>`;
  },

  paid() {
    const l = lang();
    return `<section class="screen sheet done">
      <div class="sheet-card">
        <div class="mark">${icons.tick}</div>
        <h1>${esc(t(l, 'paidTitle'))}</h1>
        <p class="lede">${esc(t(l, 'paidLede', state.released.name))}</p>
        <div class="choice">
          <button class="btn primary" data-action="paid-yes">${esc(t(l, 'paidYes'))}</button>
          <button class="btn" data-action="home">${esc(t(l, 'paidNo'))}</button>
        </div>
      </div>
    </section>`;
  },

  cancelled() {
    const l = lang();
    return `<section class="screen sheet done">
      <div class="sheet-card">
        <div class="mark neutral">${icons.tick}</div>
        <h1>${esc(t(l, 'cancelledTitle'))}</h1>
        <p class="lede">${esc(t(l, 'cancelledLede'))}</p>
        <div class="helpline">
          <h2>${esc(t(l, 'helplineTitle'))}</h2>
          <p>${t(l, 'helplineHtml')}</p>
        </div>
        <button class="btn primary" data-action="home">${esc(t(l, 'done'))}</button>
      </div>
    </section>`;
  },

  pair() {
    const l = lang();
    const h = state.helper;
    const link = `${baseUrl()}#pair=${encodePayload({ s: h.secret, n: state.user.name })}`;
    return `<section class="screen sheet">
      <div class="sheet-card pair-card">
        <div>
          ${back()}
          <h1>${esc(t(l, 'pairHelperPhone', h.name))}</h1>
          <p class="lede">${esc(t(l, 'pairLede', h.name))}</p>
          <p class="small">${esc(t(l, 'pairWarn'))}</p>
        </div>
        <div class="qr-box"><img src="${qrDataUrl(link, 4)}" alt="${esc(t(l, 'pairAlt'))}"></div>
      </div>
    </section>`;
  },
};

function reasonList(reasons) {
  const l = lang();
  return `<ul class="reasons">${reasons.map((r) => `<li><span class="pts">+${r.points}</span><span>${esc(reasonText(r, l))}</span></li>`).join('')}</ul>`;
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
  const l = lang();
  if (st.phase === 'waiting-call') {
    const kind = state.phone.call.kind === 'internet' ? t(l, 'callKindInternet') : t(l, 'callKindUnknown');
    return t(l, 'clockWaiting', kind, state.hold.minutes);
  }
  if (st.phase === 'countdown') return t(l, state.hold.callKind === 'none' && state.phone.call.kind === 'none' ? 'clockCountdownNoCall' : 'clockCountdown', state.speed > 1);
  return t(l, 'clockReady');
}

/* ---------- The trusted person's phone ---------- */

async function renderHelper(req, secret, elderName, demo) {
  activeHelper = { req, secret, elderName, demo };
  if (!demo) document.body.classList.add('trusted');
  const phone = $('#phone');
  const l = lang();
  phone.lang = LANGS[l].tag;
  const ok = Boolean(secret);
  setCaption('helper');
  phone.scrollTop = 0;
  window.scrollTo(0, 0);
  updateChrome('helper');
  const callKind = t(l, req.callKind === 'internet' ? 'callKindInternet' : req.callKind === 'contact' ? 'callKindContact' : 'callKindUnknown');
  const whose = demo ? state.helper.name : t(l, 'helperYour');
  const pairedText = ok ? t(l, 'helperPairedSuffix', esc(elderName)) : t(l, 'helperNotPairedSuffix');
  phone.innerHTML = `${state.mode === 'demo' ? '<div class="mode-banner simulated"><b>DEMO · SIMULATED</b><span>' + esc(t(l, 'demoHelperBanner')) + '</span></div>' : ''}<section class="screen helper">
    <div class="helper-banner">${demo ? `<button class="back" data-action="open-hold">${icons.chevron}${esc(t(l, 'helperBack', elderName))}</button>` : ''}<span>${esc(!demo && ok ? t(l, 'helperTrusted', elderName) : t(l, 'helperViewing', whose, pairedText))}</span></div>
    <div class="helper-grid">
      <div class="card">
        <span class="sheet-icon warn">${icons.pause}</span>
        <h1>${esc(t(l, 'helperStopped', elderName))}</h1>
        <div class="facts">
          <div class="fact"><span>${esc(t(l, 'helperAmount'))}</span><b>${showINR(req.amount)}</b></div>
          <div class="fact"><span>${esc(t(l, 'helperTo'))}</span><b>${req.name && req.name !== req.vpa ? `${esc(req.name)}<br>` : ''}${esc(req.vpa)}</b></div>
          <div class="fact"><span>${esc(t(l, 'helperDuring'))}</span><b>${req.callMins ? esc(t(l, req.callAfter ? 'helperAfterCall' : 'helperDuringCall', req.callMins, callKind)) : esc(t(l, 'helperDuringNone'))}</b></div>
          <div class="fact"><span>${esc(t(l, 'helperPaidBefore'))}</span><b>${req.newPayee ? esc(t(l, 'helperNever')) : esc(t(l, 'helperYes'))}</b></div>
        </div>
      </div>
      <div class="card stack">
        <p>${t(l, 'helperWarnHtml', esc(elderName))}</p>
        ${ok ? `<label class="check big"><input type="checkbox" id="spoke"> ${esc(t(l, 'helperSpoke', elderName))}</label>
        <button class="btn primary" id="show-code" disabled>${esc(t(l, 'helperShowCode'))}</button>
        <div id="code-slot"></div>` : `<p class="error">${esc(t(l, 'helperCannotMake', elderName))}</p>`}
        <button class="btn quiet" id="tell-cancel">${esc(t(l, 'helperAskCancel', elderName))}</button>
      </div>
    </div>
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
  paintTour(false);
}

/* ---------- Alerts for the trusted person ---------- */
// The paired phone encrypts each alert with a key from the pairing secret; Supabase stores only ciphertext.
const SUPABASE = 'https://tntiwuunnebhkwbuscsd.supabase.co';
const SUPABASE_KEY = 'sb_publishable_lG-WrV2WOE26kqcoSmiaAQ_BSm4ynQr'; // public by design; row-level security protects the data

async function sha256With(prefix, bytes) {
  return new Uint8Array(await crypto.subtle.digest('SHA-256', new Uint8Array([...new TextEncoder().encode(prefix), ...bytes])));
}

async function loadAlerts(secretText) {
  const secret = fromB64url(secretText);
  const pairId = [...await sha256With('thehro-pair|', secret)].map((b) => b.toString(16).padStart(2, '0')).join('');
  const r = await fetch(`${SUPABASE}/rest/v1/rpc/pair_alerts_for`, {
    method: 'POST', headers: { apikey: SUPABASE_KEY, 'Content-Type': 'application/json' }, body: JSON.stringify({ p_pair: pairId }),
  });
  if (!r.ok) throw new Error(`alerts ${r.status}`);
  const key = await crypto.subtle.importKey('raw', await sha256With('thehro-alerts|', secret), 'AES-GCM', false, ['decrypt']);
  const alerts = [];
  for (const row of await r.json()) {
    try {
      const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: fromB64url(row.iv) }, key, fromB64url(row.data));
      alerts.push(JSON.parse(new TextDecoder().decode(plain)));
    } catch { /* not for this pairing */ }
  }
  return alerts;
}

// The phone's rows: a "hello" with recent activity when it signed in, then one row per call, payment or warning.
function feedOf(rows) {
  const items = [];
  for (const r of rows) {
    if (r.kind === 'hello' || r.kind === 'history') items.push(...(r.items || []));
    else if (r.kind !== 'unlinked') items.push(r);
  }
  items.sort((a, b) => b.at - a.at);
  // One SMS can be reported twice seconds apart (receiver, then notification): keep the newest, as the phone does.
  return items.filter((e, i) => !items.slice(0, i).some((n) => n.kind === e.kind && (n.at === e.at || (e.kind !== 'call' && n.at - e.at < 15000))));
}

// The server keeps a week (60 rows), so this browser keeps what it has seen; cleared on sign-out.
function keepFeed(rows) {
  let old = [];
  try { old = JSON.parse(localStorage.getItem(FEED_STORE)) || []; } catch {}
  const next = feedOf([...rows, { kind: 'history', items: old }]).slice(0, 200);
  localStorage.setItem(FEED_STORE, JSON.stringify(next));
  return next;
}

// Not a phone or tablet: no UPI app here (touch laptops included), so the phone finishes the payment.
const computer = () => !NATIVE && !(globalThis.navigator?.userAgentData?.mobile ?? /Android|iPhone|iPad|Mobile/i.test(globalThis.navigator?.userAgent || ''));
const calmPhone = () => ({ call: { kind: 'none', startedAt: null }, screenRecorded: false, remoteApp: null, message: '', messageScore: 0, messageTop: [] });

// Signing out returns to the welcome screen. From here (not from the phone), the phone is told so it forgets this browser too.
function signOut(tellPhone) {
  endTour();
  // Leaving the demo goes back to where the person was: still signed in to their phone, or the welcome screen.
  if (state.mode === 'demo') {
    state = previousStateBeforeDemo || load(); previousStateBeforeDemo = null;
    link = linkBeforeDemo; linkBeforeDemo = null; setPanel(false);
    if (link) pollPhone();
    if (state.signedIn) return go('home');
    tellPhone = false;
  }
  if (tellPhone && link) sendToPhone(link.key, { kind: 'unlinked', by: 'web', at: Date.now() }).catch(() => {});
  link = null; phoneFeed = []; linkKey = null; localStorage.removeItem(LINK_STORE); localStorage.removeItem(FEED_STORE);
  previousStateBeforeDemo = null;
  Object.assign(state, { signedIn: false, phone: calmPhone(), hold: null, draft: null, released: null });
  setPanel(false); save();
  return go('login');
}

// Writes one row locked with the link key, as the phone does. The browser gets its own anonymous Supabase user for the insert.
async function sendToPhone(secretText, payload) {
  const auth = await fetch(`${SUPABASE}/auth/v1/signup`, { method: 'POST', headers: { apikey: SUPABASE_KEY, 'Content-Type': 'application/json' }, body: '{}' });
  if (!auth.ok) throw new Error(`auth ${auth.status}`);
  const token = (await auth.json()).access_token;
  const secret = fromB64url(secretText);
  const pairId = [...await sha256With('thehro-pair|', secret)].map((b) => b.toString(16).padStart(2, '0')).join('');
  const key = await crypto.subtle.importKey('raw', await sha256With('thehro-alerts|', secret), 'AES-GCM', false, ['encrypt']);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const data = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, new TextEncoder().encode(JSON.stringify(payload))));
  const r = await fetch(`${SUPABASE}/rest/v1/pair_alerts`, {
    method: 'POST', headers: { apikey: SUPABASE_KEY, Authorization: `Bearer ${token}`, 'Content-Type': 'application/json', Prefer: 'return=minimal' },
    body: JSON.stringify({ pair_id: pairId, iv: toB64url(iv), data: toB64url(data) }),
  });
  if (!r.ok) throw new Error(`send ${r.status}`);
}

async function pollPhone() {
  if (state.screen === 'link' && linkKey) {
    const key = linkKey;
    const rows = await loadAlerts(key).catch(() => []);
    const hello = rows.find((r) => r.kind === 'hello');
    if (!hello || linkKey !== key) return;
    link = { key, device: hello.device || '', calls: !!hello.calls, messages: !!hello.messages, trusted: hello.trusted || '' };
    localStorage.setItem(LINK_STORE, JSON.stringify(link));
    linkKey = null;
    localStorage.removeItem(FEED_STORE);
    phoneFeed = keepFeed(rows);
    // Nothing from the demo or the practice panel may follow into the real, phone-backed view.
    if (state.mode === 'demo') state = previousStateBeforeDemo || freshState();
    previousStateBeforeDemo = null;
    Object.assign(state, { mode: 'browser', signedIn: true, phone: calmPhone(), hold: null, draft: null, released: null, speed: 1 });
    if (!state.user.name || state.user.name === 'Kamala') state.user.name = 'You';
    setPanel(false);
    return go('home');
  }
  if (!link) return;
  const rows = await loadAlerts(link.key).catch(() => null);
  if (!rows || !link) return;
  const hello = rows.find((r) => r.kind === 'hello');
  const out = rows.find((r) => r.kind === 'unlinked');
  if (out && (!hello || out.at > hello.at)) return signOut(false);
  if (hello) {
    Object.assign(link, { device: hello.device || link.device, calls: !!hello.calls, messages: !!hello.messages, trusted: hello.trusted || '' });
    localStorage.setItem(LINK_STORE, JSON.stringify(link));
  }
  const next = keepFeed(rows);
  const changed = JSON.stringify(next) !== JSON.stringify(phoneFeed);
  phoneFeed = next;
  if (changed && ['home', 'record'].includes(state.screen)) render();
}

// Every 3 s while the sign-in code is showing, every 30 s once signed in; never while the tab is hidden.
let phoneTick = 0;
globalThis.setInterval?.(() => {
  if (globalThis.document?.visibilityState !== 'visible') return;
  phoneTick++;
  if (state.screen === 'link' || (link && phoneTick % 10 === 1)) pollPhone();
}, 3000);

async function renderAlerts(paired) {
  document.body.classList.add('trusted');
  updateChrome('pair');
  $('#situation').hidden = true;
  const l = lang();
  const who = paired.elder || t(l, 'alertsSomeone');
  $('#phone').innerHTML = `<section class="screen helper"><div class="card stack">
    <h1>${esc(t(l, 'alertsTitle', who))}</h1>
    <p class="lede">${esc(t(l, 'alertsLede', who))}</p>
    <div id="alert-list" class="stack"><p class="hint">${esc(t(l, 'alertsChecking'))}</p></div>
    <a class="btn quiet" href="#demo">${esc(t(l, 'alertsDemo'))}</a>
  </div></section>`;
  const draw = async () => {
    const slot = $('#alert-list');
    if (!slot) return;
    try {
      const list = await loadAlerts(paired.secret);
      // One card per held payment: the newest alert about it carries the details to make its code.
      const shown = list.filter((a, i) => !a.req?.id || list.findIndex((b) => b.req?.id === a.req.id) === i);
      slot.innerHTML = shown.length ? shown.map((a, i) => `<div class="card"><b>${esc(a.title)}</b><p class="hint">${esc(new Date(a.at).toLocaleString())}</p><p>${esc(a.detail).replace(/\n/g, '<br>')}</p>${a.kind === 'hold' ? `<p><b>${esc(t(l, 'alertsCallHold', who))}</b></p>` : `<p>${esc(t(l, 'alertsCallMsg', who))}</p>`}${a.req ? `<button class="btn primary" data-req="${i}">${esc(t(l, 'alertsGiveOk', who))}</button>` : ''}</div>`).join('')
        : `<p class="hint">${esc(t(l, 'alertsNone'))}</p>`;
      slot.querySelectorAll('[data-req]').forEach((b) => b.addEventListener('click', () => renderHelper(shown[b.dataset.req].req, paired.secret, paired.elder || shown[b.dataset.req].req.by, false)));
    } catch {
      slot.innerHTML = `<p class="error">${esc(t(l, 'alertsError'))}</p>`;
    }
  };
  await draw();
  // A held payment is urgent: check often while the page is open, and at once when the person comes back to the tab.
  setInterval(() => { if (document.visibilityState === 'visible') draw(); }, 8000);
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') draw(); });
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
  document.documentElement.lang = lang();
  activeHelper = null;
  if (!state.signedIn && state.screen !== 'link') state.screen = 'login';
  const phone = $('#phone');
  phone.lang = LANGS[lang()].tag;
  // The start screen is where a mode is chosen, so no mode banner sits over it after signing out.
  const modeBanner = state.screen === 'login' ? ''
    : state.mode === 'demo'
    ? `<div class="mode-banner simulated"><b>DEMO · SIMULATED</b><span>${esc(t(lang(), 'demoBanner'))}</span><button type="button" data-action="exit-demo">${esc(t(lang(), 'demoExit'))}</button></div>`
    : state.mode === 'browser' && link
      ? `<div class="mode-banner linked"><b>${esc(t(lang(), 'linkedLabel'))}</b><span>${esc(t(lang(), 'linkedBanner', link.device || t(lang(), 'setPhone')))}</span></div>`
    : state.mode === 'browser'
      ? `<div class="mode-banner"><b>${esc(t(lang(), 'browserLabel'))}</b><span>${esc(t(lang(), 'browserBanner'))}</span><a href="https://github.com/Affan-cybersecuritist/thehro/releases/latest/download/thehro.apk">${esc(t(lang(), 'navGetApp'))}</a></div>`
      : '';
  phone.innerHTML = modeBanner + screens[state.screen]();
  // The demo panel is the demo's tool: real mode opens it only from Settings.
  $('#situation-toggle').hidden = state.mode !== 'demo';
  updateChrome(state.screen);
  lastPhase = state.hold ? holdStatus(state.hold, state.phone, Date.now(), state.speed).phase : null;
  setCaption(state.screen === 'hold' && lastPhase ? `hold:${lastPhase}` : state.screen);
  if (state.screen === 'scan') startCamera();
  if (state.screen === 'check') startPayAnywayCountdown();
  save();
  paintTour(false);
}

function go(screen) { activeHelper = null; state.screen = screen; render(); window.scrollTo(0, 0); $('#phone').scrollTop = 0; }

// The "paying or receiving?" question is only for QR codes from someone you have never paid,
// because "scan this to receive money" is the trap.
function startPayment(payee, fromQr = false) {
  state.draft = { vpa: payee.vpa, name: payee.name || payee.vpa, amount: payee.amount || null, intent: null };
  storyAdd(fromQr ? 'qr' : 'link', [payee.name, payee.vpa].filter(Boolean).join(' · '));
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
  storyAdd('held', `${showINR(d.amount)} · ${d.vpa}`);
  logEvent('held', d, `risk ${r.score}/100`);
  go('hold');
  sayHold(false);
}

function release(via) {
  const src = state.hold || state.draft;
  const how = { helper: `early, with ${state.helper.name}'s code`, timer: 'after the wait', check: 'after the check' }[via];
  if (how) logEvent('released', src, how);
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
  if (state.mode === 'demo') return renderHelper(req, state.helper.secret, state.user.name, true);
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
  const cur = lang();
  let left = 5;
  payAnywayTimer = setInterval(() => {
    const b = $('#pay-anyway');
    if (!b) return clearInterval(payAnywayTimer);
    left--;
    const l = b.querySelector('.wait-label') || b;
    if (left <= 0) { b.disabled = false; l.textContent = t(lang(), 'payAnyway'); clearInterval(payAnywayTimer); }
    else l.textContent = t(lang(), 'payAnywayCount', left);
  }, 1000);
  speakWithFeedback(checkScript(cur, { name: state.user.name, amount: state.draft.amount }), false);
}

document.addEventListener('click', (e) => {
  const el = e.target.closest('[data-action]');
  if (!el || !el.closest('#phone, .app-nav, .appbar, .upi-open')) return;
  const a = el.dataset.action;
  if (a !== 'opened-upi') e.preventDefault();
  switch (a) {
    case 'enter-demo': {
      previousStateBeforeDemo = JSON.parse(JSON.stringify(state));
      // The demo never shows or touches the real phone: park the link until the demo ends.
      linkBeforeDemo = link; link = null; phoneFeed = [];
      state.mode = 'demo'; state.signedIn = true; state.user.name = 'Kamala';
      state.history = []; state.ledger = []; state.helper.secret = newSecret(); state.hold = null; state.draft = null; state.released = null;
      state.phone = { call: { kind: 'none', startedAt: null }, screenRecorded: false, remoteApp: null, message: '', messageScore: 0, messageTop: [] };
      state.speed = 60;
      return applyPreset('arrest');
    }
    case 'enter-browser': {
      state.mode = 'browser'; state.signedIn = true; if (!state.user.name || state.user.name === 'Kamala') state.user.name = 'You';
      state.phone = calmPhone();
      // Real payments wait in real time; only the demo runs the clock at a minute per second.
      state.speed = 1;
      state.hold = null; state.draft = null; state.released = null; return go('home');
    }
    case 'exit-demo': return signOut(false);
    case 'demo-restart': return applyPreset(state.story || 'arrest');
    case 'home': return go('home');
    case 'scan': return go('scan');
    case 'upi-open': {
      // On a phone-sized screen the panel covers the phone: close it so the stop screen is seen.
      if (upiAppRisky(state.phone, Date.now())) { storyAdd('upi', 'PhonePe'); if (window.innerWidth < 900) setPanel(false); return go('upipause'); }
      const cap = $('#caption'); if (cap) cap.textContent = t(lang(), 'upiFine');
      return;
    }
    case 'upi-hang-up': if (suspiciousCallLive(state.phone)) setCall('none'); return go('home');
    case 'manual': return go('manual');
    case 'pair': return go('pair');
    case 'settings': resetArmed = false; return go('settings');
    case 'sign-in-phone': linkKey = newSecret(); return go('link');
    case 'link-back': linkKey = null; return go(state.signedIn ? 'settings' : 'login');
    case 'sign-out': return signOut(true);
    // Pretend calls and messages never mix with a real phone's activity.
    case 'open-panel': return link ? undefined : setPanel(true);
    case 'reset-all':
      if (!resetArmed) { resetArmed = true; return render(); }
      resetArmed = false; localStorage.clear(); link = null; phoneFeed = []; state = freshState(); return render();
    case 'open-hold': return go(state.hold ? 'hold' : 'home');
    case 'lang':
      state.user.lang = normalizeLang(el.dataset.lang);
      if (activeHelper) {
        save();
        renderHelper(activeHelper.req, activeHelper.secret, activeHelper.elderName, activeHelper.demo);
      } else {
        render();
        syncPanel();
        if (state.screen === 'hold') sayHold(false);
      }
      return;
    case 'sample': return startPayment(parseUpi(SAMPLES[Number(el.dataset.i)].link), true);
    case 'pay-known': { const p = state.history.find((h) => h.vpa === el.dataset.vpa); return startPayment({ vpa: p.vpa, name: p.name }); }
    case 'intent':
      state.draft.intent = el.dataset.intent;
      if (el.dataset.intent === 'receive') return runCheck();
      return go('amount');
    case 'cancel': storyAdd('stopped', (state.hold || state.draft)?.vpa || ''); logEvent('cancelled', state.hold || state.draft, ''); state.hold = null; state.draft = null; globalThis.speechSynthesis?.cancel(); NATIVE?.stopSpeaking(); return go('cancelled');
    case 'pay-anyway': return release('check');
    case 'release-timer': return release('timer');
    case 'ask-helper': return askHelper();
    case 'helper-demo': return renderHelper(helperRequest(), state.helper.secret, state.user.name, true);
    case 'speak-hold': return sayHold(true);
    case 'speak-check': return speakWithFeedback(checkScript(lang(), { name: state.user.name, amount: state.draft.amount }), true);
    case 'speak-block': return speakWithFeedback(blockScript(lang(), { name: state.user.name }), true);
    case 'opened-upi': setTimeout(() => go('paid'), 400); return;
    case 'record': recordCheck = null; return go('record');
    case 'verify-record': verify(state.ledger || []).then((v) => { recordCheck = v.ok ? { ok: true, kind: 'match', n: state.ledger.length } : { ok: false, kind: 'broken', n: v.badAt + 1 }; render(); }); return;
    case 'tamper-record': {
      const copy = (state.ledger || []).map((x) => ({ ...x }));
      if (!copy.length) return;
      const was = copy[0].amount;
      copy[0].amount = Math.max(1, Math.round(was / 10));
      verify(copy).then((v) => { recordCheck = { ok: v.ok, kind: 'tamper', was: showINR(was), now: showINR(copy[0].amount), badAt: v.badAt + 1 }; render(); });
      return;
    }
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

let cameraTurn = 0;
async function startCamera() {
  const turn = ++cameraTurn;
  const msg = $('#cam-msg');
  if (!navigator.mediaDevices?.getUserMedia) { msg.textContent = t(lang(), 'noCamera'); return; }
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' }, audio: false });
    // Left Pay, or Pay was opened again, while the browser was still asking for the camera.
    if (turn !== cameraTurn || state.screen !== 'scan') { stream.getTracks().forEach((t) => t.stop()); return; }
    camera = { stream, timer: null };
    const video = document.createElement('video');
    video.setAttribute('playsinline', '');
    video.muted = true;
    video.srcObject = stream;
    $('#viewfinder').prepend(video);
    await video.play();
    if (camera?.stream !== stream) return;
    msg.textContent = '';
    const detector = 'BarcodeDetector' in window ? new window.BarcodeDetector({ formats: ['qr_code'] }) : null;
    const canvas = document.createElement('canvas');
    const ctx = canvas.getContext('2d', { willReadFrequently: true });
    camera.timer = setInterval(async () => {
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
      if (p) { stopCamera(); startPayment(p, true); } else if (msg) msg.textContent = t(lang(), qrProblem(text));
    }, 350);
  } catch {
    msg.textContent = t(lang(), 'cameraBlocked');
  }
}
// Another tab or a minimised window shouldn't keep the camera light on.
globalThis.document?.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'hidden') stopCamera();
  else if (state.screen === 'scan' && !camera) startCamera();
});
function stopCamera() {
  cameraTurn++;
  globalThis.document?.querySelectorAll('#viewfinder video').forEach((v) => v.remove());
  if (!camera) return;
  clearInterval(camera.timer);
  camera.stream.getTracks().forEach((t) => t.stop());
  camera = null;
}

// Why a scanned code isn't a payment, in plain words: AutoPay and collect QRs take money again and again; a website QR leads to fake pay pages.
function qrProblem(raw = '') {
  const v = String(raw).trim();
  if (/^upi:\/\/(?:mandate|collect)\b/i.test(v)) return 'qrAutopay';
  if (/^https?:\/\//i.test(v)) return 'qrWebsite';
  return 'notUpiQr';
}

/* ---------- The call story: one call and everything that followed it ---------- */

function storyAdd(kind, detail = '') {
  const st = state.phone.story;
  if (!storyActive(st, Date.now())) return;
  st.events.push({ at: Date.now(), kind, detail: String(detail).slice(0, 80) });
}

function storyCard() {
  const st = state.phone.story;
  if (!storyActive(st, Date.now()) || (st.trust !== 'unknown' && st.events.length === 0)) return '';
  const l = lang();
  const now = Date.now();
  const score = storyRisk(st);
  const level = storyLevel(score);
  const who = t(l, 'demoCall')[st.kind] || t(l, 'demoCall').unknown;
  const mins = Math.max(0, Math.floor((now - (st.endedAt ?? st.startedAt)) / MIN));
  const seen = new Set();
  const steps = st.events.filter((e) => { const k = e.kind + '|' + e.detail; if (seen.has(k)) return false; seen.add(k); return true; });
  const ev = t(l, 'storyEv');
  return `<section class="panel story story-${level}">
    <div class="panel-title"><h2>${esc(t(l, 'storyTitle'))}</h2><span>${esc(st.endedAt == null ? t(l, 'storyLive', who, mins) : t(l, 'storyEnded', who, mins))}</span></div>
    <p class="story-level"><b>${esc(t(l, level === 'danger' ? 'storyDanger' : level === 'careful' ? 'storyCareful' : 'storyCalm'))}</b></p>
    <div class="story-meter" role="meter" aria-valuemin="0" aria-valuemax="100" aria-valuenow="${score}" aria-label="${esc(t(l, 'storyRisk', score))}"><i style="width:${score}%"></i></div>
    <small>${esc(t(l, 'storyRisk', score))}</small>
    <ul class="story-steps">${steps.map((e) => `<li>⚠ ${esc(ev[e.kind] ? ev[e.kind](e.detail) : e.kind)}</li>`).join('')}</ul>
    <small>${esc(t(l, 'storyNote'))}</small>
  </section>`;
}

/* ---------- The phone situation panel (simulated signals) ---------- */

// Same rule as Android's UpiAppGuard: a UPI app opened during an unknown or WhatsApp call, or within half an hour of an unknown one.
export function upiAppRisky(phone, now) {
  if (suspiciousCallLive(phone)) return true;
  if (phone.call.kind === 'contact' && (phone.call.reports || 0) >= REPORTS_CONFIRMED) return true;
  const r = phone.recentCall;
  if (phone.call.kind !== 'none' || !r || now - r.endedAt < 0 || now - r.endedAt > RECENT_CALL_MINUTES * MIN) return false;
  return (r.trust || 'unknown') === 'unknown' || (r.reports || 0) >= REPORTS_CONFIRMED;
}

function setCall(kind, minsAgo = 0) {
  const was = state.phone.call;
  // Hanging up doesn't end the scam: the call stays linked to the next payment for half an hour, as on Android.
  if (kind === 'none' && was && was.kind !== 'none' && was.startedAt) {
    state.phone.recentCall = { endedAt: Date.now(), minutes: Math.max(0, Math.floor((Date.now() - was.startedAt) / MIN)), savedContact: was.savedContact ?? false, trust: was.trust || 'unknown', reports: was.reports || 0 };
  } else if (kind !== 'none') state.phone.recentCall = null;
  state.phone.call = kind === 'none' ? { kind: 'none', startedAt: null } : { kind, startedAt: Date.now() - minsAgo * MIN };
  // Each incoming call starts its story; hanging up keeps it open for the next half hour.
  if (kind === 'none') { if (state.phone.story && state.phone.story.endedAt == null) state.phone.story.endedAt = Date.now(); }
  else if (!was || was.kind === 'none' || !state.phone.story) {
    state.phone.story = { startedAt: state.phone.call.startedAt, endedAt: null, kind, internet: kind === 'internet', trust: kind === 'contact' ? 'saved' : 'unknown', reports: 0, events: [] };
  }
  syncPanel();
}

function setMessage(text) {
  if (text !== state.phone.message) state.phone.messageAt = text.trim() ? Date.now() : null;
  // A new message while a call is in play is the caller's own message in this demo: it joins the call's story.
  if (text.trim() && !String(state.phone.message || '').trim()) storyAdd('sms', (text.match(/[a-z0-9._-]{2,}@[a-z][a-z0-9]{1,30}/i) || [''])[0]);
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
  document.querySelectorAll('[data-preset]').forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.preset === state.story)));
  document.querySelectorAll('input[name="speed"]').forEach((r) => { r.checked = Number(r.value) === state.speed; });
  $('#screen-rec').checked = ph.screenRecorded;
  $('#remote-app').checked = Boolean(ph.remoteApp);
  if ($('#message').value !== ph.message) $('#message').value = ph.message;
  const out = $('#model-out');
  if (!ph.message.trim()) out.textContent = t(lang(), 'modelNone');
  else out.innerHTML = ph.messageTop.length ? t(lang(), 'modelMatched', ph.messageTop.map(esc).join(', ')) : esc(t(lang(), 'modelNoMatch'));
  updateCallLabel();
  refreshWatch();
  save();
}

function updateCallLabel() {
  const ph = state.phone;
  const names = t(lang(), 'demoCall');
  const label = ph.call.kind === 'none' ? t(lang(), 'callNotOn') : t(lang(), 'callSoFar', names[ph.call.kind], mmss(Date.now() - ph.call.startedAt));
  $('#call-length').textContent = label;
  $('#situation-summary').textContent = ph.call.kind === 'none' ? t(lang(), 'demoNoCall') : `${t(lang(), 'demoCall')[ph.call.kind]} · ${mmss(Date.now() - ph.call.startedAt)}`;
}

// A story starts from nothing: its own call, message and payee, no payment, hold or past payees.
function applyPreset(name) {
  const p = PRESETS[name];
  globalThis.speechSynthesis?.cancel();
  Object.assign(state, { story: name, hold: null, draft: null, result: null, released: null, codeTries: 0 });
  if (state.mode === 'demo') { state.history = []; state.ledger = []; }
  state.phone.screenRecorded = p.screenRecorded;
  state.phone.remoteApp = p.remoteApp;
  state.phone.recentCall = null;
  state.phone.story = null;
  state.phone.call = { kind: 'none', startedAt: null };
  setCall(p.call.kind, p.call.minsAgo || 0);
  setMessage(p.message);
  go('home');
  if (state.mode === 'demo') startTour(name);
}

function wirePanel() {
  // In the app, touching the Demo panel switches from the phone's real signals to made-up ones.
  if (NATIVE) {
    $('#situation-body').addEventListener('change', markManual, true);
    $('#situation-body').addEventListener('click', (e) => { if (e.target.closest('[data-preset],[data-call-shift]')) markManual(); }, true);
    const note = $('.situation-note');
    if (note) note.dataset.i18n = 'panelNoteNative';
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
  $('#reset').addEventListener('click', () => {
    if (state.mode === 'demo') return applyPreset(state.story || 'arrest');
    localStorage.removeItem(STORE); state = freshState(); syncPanel(); go('home');
  });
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

/* ---------- Guided tour: one story, step by step, pointing at the real control ---------- */
// Each step names the screen it needs (`at`), whether the story's call is on, the element to light up,
// and whether tapping that element moves on (`tap`: ms to let the app react first). Text is tourStories[story][i].
const STORY_PAYEE = {
  arrest: { qr: 1 },
  olx: { qr: 2 },
  plumber: { vpa: 'selvam.plumber@oksbi', name: 'selvam.plumber@oksbi', amount: 800 },
  quiet: { qr: 0, amount: 600 },
};
const CHIPS = { at: null, panel: 1, el: '.chips' };
const TOURS = {
  arrest: [
    { at: 'home', call: 1 },
    { at: 'home', call: 1, el: '#watch' },
    { at: 'home', call: 1, panel: 1, el: '#msg-box' },
    { at: 'home', call: 1, el: '.qa[data-action="scan"]', tap: 400 },
    { at: 'scan', call: 1, el: '[data-action="sample"][data-i="1"]', tap: 400 },
    { at: 'intent', call: 1, el: '[data-intent="pay"]', tap: 400 },
    { at: 'amount', call: 1, el: '#amount-form .btn', tap: 400 },
    { at: 'hold', call: 1, el: '.timer' },
    { at: 'hold', call: 1, el: '.hold-side .card' },
    { at: 'hold', call: 1, panel: 1, el: '#call-kind label', tap: 900 },
    { at: 'hold', call: 0, el: '.timer' },
    // The scammer rings back: the clock goes back to waiting. This is the part no warning screen does.
    { at: 'hold', call: 0, panel: 1, el: '#call-kind label:nth-child(3)', tap: 900 },
    { at: 'hold', call: 1, el: '.timer' },
    { at: 'hold', call: 1, el: '[data-action="helper-demo"]', tap: 400 },
    { at: 'helper', call: 1, el: '#show-code', tap: 2600 },
    { at: 'code', call: 1, el: '#code-form .btn', tap: 600 },
    { at: 'pay', novelty: 1 },
    { ...CHIPS, at: 'pay' },
  ],
  olx: [
    { at: 'home' },
    { at: 'home', panel: 1, el: '#msg-box' },
    { at: 'home', el: '.qa[data-action="scan"]', tap: 400 },
    { at: 'scan', el: '[data-action="sample"][data-i="2"]', tap: 400 },
    { at: 'intent', el: '[data-intent="receive"]', tap: 400 },
    { at: 'block', el: '.block-card h1' },
    { at: 'block', el: '.block-card [data-action="cancel"]', tap: 400 },
    { at: 'cancelled', el: '.helpline' },
    { ...CHIPS, at: 'cancelled' },
  ],
  plumber: [
    { at: 'home', call: 1 },
    { at: 'home', call: 1, el: '#watch' },
    { at: 'home', call: 1, el: '.sa[data-action="manual"]', tap: 400 },
    { at: 'manual', call: 1, el: '#manual-form .btn', tap: 400 },
    { at: 'amount', call: 1, el: '#amount-form .btn', tap: 400 },
    { at: 'hold', call: 1, el: '.hold-side .card' },
    { at: 'hold', call: 1, panel: 1, el: '#call-kind label', tap: 900 },
    { at: 'hold', call: 0, el: '.timer' },
    { ...CHIPS, at: 'hold', call: 0 },
  ],
  quiet: [
    { at: 'home' },
    { at: 'home', el: '#watch' },
    { at: 'home', el: '.qa[data-action="scan"]', tap: 400 },
    { at: 'scan', el: '[data-action="sample"][data-i="0"]', tap: 400 },
    { at: 'intent', el: '[data-intent="pay"]', tap: 400 },
    { at: 'amount', el: '#amount-form .btn', tap: 400 },
    { at: 'check', el: '.reasons-box' },
    { at: 'check', el: '#pay-anyway', tap: 400 },
    { ...CHIPS, at: 'pay' },
  ],
};
let tour = null;
let tourTimer = null;

function storyPayee(story, intent = 'pay') {
  const p = STORY_PAYEE[story];
  const qr = p.qr != null ? parseUpi(SAMPLES[p.qr].link) : p;
  return { vpa: qr.vpa, name: qr.name || qr.vpa, amount: qr.amount || p.amount || null, intent };
}

// Brings the app to the screen a step needs, from wherever it is, so Next and Back always work.
function tourStage(step, story) {
  const at = step.at;
  const PRE = ['home', 'scan', 'manual', 'intent', 'amount'];
  const stale = state.hold || state.draft;
  if (PRE.includes(at)) Object.assign(state, { hold: null, released: null, result: null });
  if (at === 'home' && (state.screen !== 'home' || activeHelper || stale)) { state.draft = null; go('home'); }
  if (at === 'scan' && state.screen !== 'scan') go('scan');
  if (at === 'manual' && state.screen !== 'manual') go('manual');
  if (at === 'intent' && state.screen !== 'intent') { state.draft = storyPayee(story, null); go('intent'); }
  if (at === 'amount' && state.screen !== 'amount') { state.draft = storyPayee(story); go('amount'); }
  if (at === 'check' && state.screen !== 'check') { state.draft = storyPayee(story); runCheck(); }
  if (at === 'block' && state.screen !== 'block') { state.draft = storyPayee(story, 'receive'); runCheck(); }
  if (at === 'cancelled' && state.screen !== 'cancelled') { state.hold = null; state.draft = null; go('cancelled'); }
  if (['hold', 'helper', 'code'].includes(at)) {
    if (!state.hold) { state.draft = storyPayee(story); runCheck(); }
    if (at !== 'helper' && (state.screen !== 'hold' || activeHelper)) go('hold');
  }
  if (at === 'pay' && state.screen !== 'pay') {
    if (state.screen === 'check') release('check');
    else { if (!state.hold) { state.draft = storyPayee(story); runCheck(); } release('helper'); }
  }
  // Typed fields the person would fill in: fill them if they are still empty.
  const p = storyPayee(story);
  if (at === 'manual' && $('#vpa') && !$('#vpa').value) $('#vpa').value = p.vpa;
  if (at === 'amount' && $('#amt') && !$('#amt').value && p.amount) $('#amt').value = p.amount;
  if (at === 'helper') {
    if (!activeHelper) renderHelper(helperRequest(), state.helper.secret, state.user.name, true);
    const spoke = $('#spoke');
    if (spoke && !spoke.checked) { spoke.checked = true; spoke.dispatchEvent(new Event('change')); }
  }
  if (at === 'code' && $('#code') && !$('#code').value) {
    releaseCode(state.helper.secret, helperRequest()).then((c) => { if ($('#code') && !$('#code').value) $('#code').value = c; });
  }
}

function startTour(story) {
  tour = { story, i: 0, busy: false };
  showStep();
}
function endTour() {
  tour = null;
  clearInterval(tourTimer);
  $('#tour')?.remove();
}

function showStep() {
  if (!tour) return;
  const step = TOURS[tour.story][tour.i];
  const p = PRESETS[tour.story];
  if (step.call === 1 && state.phone.call.kind === 'none') setCall(p.call.kind, p.call.minsAgo || 0);
  if (step.call === 0 && state.phone.call.kind !== 'none') setCall('none');
  tourStage(step, tour.story);
  setPanel(Boolean(step.panel) || wide());
  paintTour(true);
  // The panel slides in over 0.4 s: aim again once it has arrived.
  if (step.panel) setTimeout(() => { if (tour && TOURS[tour.story][tour.i] === step) placeTour(true); }, 450);
  clearInterval(tourTimer);
  tourTimer = setInterval(() => placeTour(false), 250);
}

function tourMove(by) {
  if (!tour) return;
  const n = TOURS[tour.story].length;
  if (tour.i + by >= n) return endTour();
  tour.i = Math.max(0, tour.i + by);
  tour.busy = false;
  showStep();
}

// Draws the coach mark in the current language; called on each step, render and language change.
function paintTour(scroll) {
  if (!tour) return;
  const l = lang();
  const steps = TOURS[tour.story];
  const step = steps[tour.i];
  const last = tour.i === steps.length - 1;
  let box = $('#tour');
  if (!box) {
    box = document.createElement('div');
    box.id = 'tour';
    box.className = 'tour';
    document.body.append(box);
  }
  box.innerHTML = `<div class="tour-dim"></div><div class="tour-hole"></div>
    <div class="tour-tip" role="dialog" aria-label="${esc(t(l, 'pathDemo'))}">
      <div class="tour-dots" aria-hidden="true">${steps.map((_, i) => `<i class="${i === tour.i ? 'on' : i < tour.i ? 'done' : ''}"></i>`).join('')}</div>
      ${step.novelty ? `<h2 class="tour-title">${esc(t(l, 'tourStories')[tour.story][tour.i])}</h2>
      <ol class="tour-novel">${t(l, 'novelty').map((x, i) => `<li><span>${[icons.clock, icons.key, icons.shield][i]}</span><p>${esc(x)}</p></li>`).join('')}</ol>`
      : `<p class="tour-text" aria-live="polite">${esc(t(l, 'tourStories')[tour.story][tour.i])}</p>`}
      ${step.tap ? `<p class="tour-tap">👆 ${esc(t(l, 'tourTap'))}</p>` : ''}
      <div class="tour-btns">
        ${last ? '' : `<button type="button" class="tour-skip" data-tour="skip">${esc(t(l, 'tourSkip'))}</button>`}
        <span>${tour.i + 1} / ${steps.length}</span>
        ${tour.i ? `<button type="button" class="tour-back" data-tour="back">${esc(t(l, 'tourBack'))}</button>` : ''}
        <button type="button" class="tour-next" data-tour="next">${esc(t(l, last ? 'tourDone' : 'tourNext'))}</button>
      </div>
    </div>`;
  placeTour(scroll);
}

function placeTour(scroll) {
  const box = $('#tour');
  if (!tour || !box) return;
  const step = TOURS[tour.story][tour.i];
  const el = step.el ? $(step.el) : null;
  const tip = box.querySelector('.tour-tip');
  const hole = box.querySelector('.tour-hole');
  const dim = box.querySelector('.tour-dim');
  // The phone's bottom menu stays usable: the coach mark never goes below its top edge.
  const nav = $('.bottom-nav');
  const navTop = nav && window.getComputedStyle(nav).display !== 'none' ? nav.getBoundingClientRect().top : window.innerHeight;
  const W = window.innerWidth, H = Math.min(window.innerHeight, navTop);
  const w = Math.min(step.novelty ? 520 : 380, W - 24);
  tip.style.width = `${w}px`;
  box.classList.toggle('centered', !el);
  if (!el) { dim.style.clipPath = ''; tip.style.left = `${(W - w) / 2}px`; tip.style.top = `${Math.max(12, (H - tip.offsetHeight) / 2)}px`; return; }
  if (scroll) el.scrollIntoView?.({ block: 'center' }); // instant, so the spotlight never chases a moving page
  let r = el.getBoundingClientRect();
  // Still off screen (a panel was sliding in, or the page moved): bring it back.
  if (r.bottom < 0 || r.top > H) { el.scrollIntoView?.({ block: 'center' }); r = el.getBoundingClientRect(); }
  const pad = 6;
  const [x1, y1, x2, y2] = [r.left - pad, r.top - pad, r.right + pad, r.bottom + pad];
  Object.assign(hole.style, { left: `${x1}px`, top: `${y1}px`, width: `${x2 - x1}px`, height: `${y2 - y1}px` });
  dim.style.clipPath = `polygon(evenodd, 0 0, 100% 0, 100% 100%, 0 100%, 0 0, ${x1}px ${y1}px, ${x2}px ${y1}px, ${x2}px ${y2}px, ${x1}px ${y2}px, ${x1}px ${y1}px)`;
  const th = tip.offsetHeight;
  const clamp = (v, lo, hi) => Math.min(Math.max(lo, v), hi);
  let top = r.bottom + 14;
  let left = clamp(r.left + r.width / 2 - w / 2, 12, W - w - 12);
  if (top + th > H - 12) top = r.top - th - 14;
  if (top < 12) {
    // Too tall to go above or below: sit beside it if there is room, else dock to the bottom edge.
    top = clamp(r.top, 12, H - th - 12);
    if (r.left - w - 14 >= 12) left = r.left - w - 14;
    else if (W - r.right - w - 14 >= 12) left = r.right + 14;
    else top = H - th - 12;
  }
  tip.style.top = `${top}px`;
  tip.style.left = `${left}px`;
}

document.addEventListener('click', (e) => {
  const b = e.target.closest('[data-tour]');
  if (b) { e.preventDefault(); return b.dataset.tour === 'skip' ? endTour() : tourMove(b.dataset.tour === 'back' ? -1 : 1); }
  // Tapping the lit-up control does what it always does, then the tour moves on.
  const step = tour && TOURS[tour.story][tour.i];
  const el = step?.tap && $(step.el);
  if (!el || tour.busy || !el.contains(e.target)) return;
  tour.busy = true;
  const at = tour.i;
  setTimeout(() => { if (tour && tour.i === at) tourMove(1); }, step.tap);
}, true);
globalThis.addEventListener?.('resize', () => placeTour(false));
document.addEventListener('keydown', (e) => {
  if (!tour || typing(e.target)) return;
  if (e.key === 'ArrowRight') tourMove(1);
  else if (e.key === 'ArrowLeft') tourMove(-1);
  else if (e.key === 'Escape') endTour();
});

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
  const l = lang();
  return `<button class="pending setup" data-action="native-setup"><span class="pending-icon">${icons.phone}</span><span><b>${esc(t(l, 'nativeSetupTitle'))}</b><span>${esc(t(l, 'nativeSetupSub'))}</span></span>${icons.chevron}</button>`;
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
  const hc = $('#hero-clock');
  if (hc) hc.textContent = mmss(Date.now() - HERO_CALL_FROM);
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
      const l = lang();
      localStorage.setItem(HELPER_STORE, JSON.stringify({ secret: p.s, elder: p.n }));
      updateChrome('pair');
      document.body.classList.add('trusted');
      $('#phone').innerHTML = `<section class="screen done"><div class="mark">${icons.tick}</div><h1>${esc(t(l, 'pairedTitle', p.n))}</h1><p class="lede">${esc(t(l, 'pairedLede', p.n))}</p><p class="lede">${esc(t(l, 'pairedBookmark', p.n))}</p><a class="btn primary" href="#alerts">${esc(t(l, 'pairedSeeAlerts', p.n))}</a></section>`;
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
  if (hash.startsWith('#link=')) {
    history.replaceState(null, '', baseUrl());
    $('#situation').hidden = true;
    $('#phone').innerHTML = `<section class="screen sheet"><div class="sheet-card"><h1>${esc(t(lang(), 'linkTitle'))}</h1><p class="lede">${esc(t(lang(), 'linkOpenedOnPhone'))}</p><a class="btn primary" href="${APK}">${esc(t(lang(), 'navGetApp'))}</a></div></section>`;
    return;
  }
  // A trusted person's browser opens on their family member's alerts; #demo shows the normal demo.
  const pairedHelper = JSON.parse(localStorage.getItem(HELPER_STORE) || 'null');
  if (pairedHelper?.secret && (hash === '' || hash === '#alerts')) return renderAlerts(pairedHelper);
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
// A second help or pairing link opened in the same tab changes only the #part; load it properly.
globalThis.document?.addEventListener('input', (e) => {
  if (e.target.id !== 'set-name') return;
  state.user.name = e.target.value.trim() || state.user.name;
  save();
});
// A QR forwarded as a photo or screenshot: decode it the same way as a camera frame.
globalThis.document?.addEventListener('change', async (e) => {
  if (e.target.id !== 'qr-file' || !e.target.files[0]) return;
  const msg = $('#cam-msg');
  try {
    const bmp = await createImageBitmap(e.target.files[0]);
    const canvas = document.createElement('canvas');
    canvas.width = bmp.width; canvas.height = bmp.height;
    const ctx = canvas.getContext('2d');
    ctx.drawImage(bmp, 0, 0);
    const raw = window.jsQR(ctx.getImageData(0, 0, bmp.width, bmp.height).data, bmp.width, bmp.height)?.data || '';
    const p = parseUpi(raw);
    if (p) { stopCamera(); startPayment(p, true); } else if (msg) msg.textContent = t(lang(), raw ? qrProblem(raw) : 'notUpiQr');
  } catch { if (msg) msg.textContent = t(lang(), 'notUpiQr'); }
});
globalThis.addEventListener?.('hashchange', () => { if (/^#(help=|pair=|alerts$|demo$)/.test(location.hash)) location.reload(); });
