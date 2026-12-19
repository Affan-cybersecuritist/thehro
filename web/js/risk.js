// Thehro's risk check. Every point comes from something the phone can see right now,
// and every point is shown to the user with its reason. No hidden model, no server.
//
import { formatINR } from './upi.js';

// Levels:
//   clear  (< 30)   pay straight away through your UPI app
//   check  (30-59)  one screen of plain reasons, read aloud, then you decide
//   hold   (>= 60)  the payment waits: while the call is live, and for HOLD_MINUTES after it ends
//   block           a QR code scanned "to receive money" (QR codes only ever send money)

export const LEVELS = { CHECK: 15, HOLD: 45 };

export const HOLD_MINUTES = { normal: 30, large: 60 };
export const LARGE_AMOUNT = 50000; // matches the RBI proposal's trusted-person threshold

const MIN = 60 * 1000;

export function usualAmount(history) {
  const amounts = history.map((h) => h.amount).filter((a) => a > 0).sort((a, b) => a - b);
  if (!amounts.length) return 0;
  const mid = Math.floor(amounts.length / 2);
  return amounts.length % 2 ? amounts[mid] : (amounts[mid - 1] + amounts[mid]) / 2;
}

export function isKnownPayee(vpa, history) {
  return history.some((h) => h.vpa === vpa);
}

// A call is context only. It raises risk when independent payment/message signals exist.
export function suspiciousCallLive(phone) {
  return phone.call.kind === 'unknown' || phone.call.kind === 'internet';
}

export function callMinutes(phone, now) {
  if (!phone.call.startedAt || phone.call.kind === 'none') return 0;
  return Math.max(0, Math.floor((now - phone.call.startedAt) / MIN));
}

// Same words as the Android engine. shortcut: substring match can hit rare innocent names; add a payee allowlist if it misfires.
const IMPERSONATION = /rbi|reserve ?bank|police|cbi|customs|cyber ?cell|narcotic|income ?tax|refund|kyc|court|digital ?arrest|govt|government/i;
// A UPI ID, not an email: the handle after @ has no dot.
const VPA_IN_TEXT = /[a-z0-9._-]{2,}@[a-z][a-z0-9]{1,30}(?![.\w])/gi;
export function vpasInText(text = '') {
  return [...new Set((text.match(VPA_IN_TEXT) || []).map((v) => v.toLowerCase()))].slice(0, 5);
}

// Swapped-QR check (same as Android): same payee name, or a UPI ID one or two letters away from one you have paid.
export function swapped(before, now) {
  const a = String(before.vpa || '').toLowerCase(); const b = String(now.vpa || '').trim().toLowerCase();
  if (!a || a === b) return false;
  const name = String(before.name || '').trim().toLowerCase();
  if (name && name !== a && name === String(now.name || '').trim().toLowerCase()) return true;
  if (a.split('@')[0].length < 6) return false;
  let prev = Array.from({ length: b.length + 1 }, (_, j) => j);
  for (let i = 1; i <= a.length; i++) {
    const cur = [i];
    for (let j = 1; j <= b.length; j++) cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
    prev = cur;
  }
  return prev[b.length] <= 2;
}

export function assess(payment, phone, history, now = Date.now()) {
  const reasons = [];
  const add = (id, points, text, meta) => reasons.push(meta ? { id, points, text, meta } : { id, points, text });

  if (payment.intent === 'receive') {
    return {
      level: 'block',
      score: 100,
      reasons: [{ id: 'qr-receive', points: 100, text: 'You scanned a QR code to receive money. Scanning a QR code can only send money from your account.' }],
      holdMinutes: 0,
    };
  }

  const known = isKnownPayee(payment.vpa, history);
  const usual = usualAmount(history);
  const mins = callMinutes(phone, now);

  if (!known) add('new-payee', 15, "You haven't paid this UPI ID through Thehro before.");
  const lookalike = known ? null : (history || []).find((h) => swapped(h, payment));
  if (lookalike) add('qr-swap', 35, `This looks like ${lookalike.name || lookalike.vpa}, who you paid before at ${lookalike.vpa}, but the money would go to ${payment.vpa}. Scammers paste their own QR sticker over a shop's real one. Ask the person to read out their UPI ID before you pay.`, { was: lookalike.vpa });
  const unusualAmount = usual > 0 && payment.amount >= usual * 3 && payment.amount >= 2000;
  const highAmount = payment.amount >= 10000;
  if (unusualAmount) add('big-amount', 15, `This is much more than you usually send (around ${formatINR(Math.round(usual))}).`, { usual: Math.round(usual) });
  if (highAmount) add('over-10k', 10, 'It is above Rs 10,000.');
  const impersonation = IMPERSONATION.test(`${payment.name || ''} ${payment.vpa.split('@')[0]}`);
  const vpaFromMessage = phone.messageScore >= 0.3 && vpasInText(phone.message).includes(payment.vpa.toLowerCase());
  if (impersonation) add('impersonation', 25, 'The payee name or UPI ID uses an official or refund word (RBI, police, KYC, refund). Banks and government never collect money through a personal UPI ID.');
  if (vpaFromMessage) add('vpa-in-message', 20, 'This UPI ID was sent to you in a message that looks like a scam.');
  if (phone.screenRecorded) add('screen', 30, 'Your screen is being shared or recorded.');
  if (phone.remoteApp) add('remote', 20, `${phone.remoteApp} can let another person see or control your screen.`, { remoteApp: phone.remoteApp });

  const hour = new Date(now).getHours();
  if (hour >= 23 || hour < 6) add('late', 5, 'It is late at night.');

  if (phone.messageScore >= 0.8) add('scam-words', 25, 'A message you got recently reads like a scam script.');
  else if (phone.messageScore >= 0.65) add('odd-words', 10, 'A message you got recently has some words scammers use.');

  const messageWarning = phone.messageScore >= 0.3;
  const callActive = suspiciousCallLive(phone);
  const independentWarning = Boolean(lookalike) || !known || unusualAmount || highAmount || phone.messageScore >= 0.3 || phone.screenRecorded || Boolean(phone.remoteApp) || impersonation || vpaFromMessage;
  if (callActive && independentWarning) {
    add('call-context', 30, "You're on a call while paying someone with warning signs. A call alone isn't a scam, but scammers keep people on the phone while they pay.");
    if (phone.call.savedContact === false) add('call-unknown', 10, "The caller's number is not saved in your contacts.");
    if (mins >= 10) add('call-long', 10, `The call has continued for ${mins} minutes while you review a flagged payment.`, { mins });
    if (mins >= 30) add('call-very-long', 10, 'The call is unusually long while this payment has other warning signals.');
  }

  const score = Math.min(100, Math.max(0, reasons.reduce((s, r) => s + r.points, 0)));
  const level = score >= LEVELS.HOLD ? 'hold' : score >= LEVELS.CHECK ? 'check' : 'clear';
  const holdMinutes = level === 'hold' ? (payment.amount >= LARGE_AMOUNT ? HOLD_MINUTES.large : HOLD_MINUTES.normal) : 0;
  return { level, score, reasons: reasons.filter((r) => r.points > 0), holdMinutes };
}

// The hold clock. It does not run while a suspicious call is live, and it starts
// again from zero if a new suspicious call comes in (scammers call back).
//   hold = { minutes, clockStartedAt: number|null }
export function tickHold(hold, phone, now = Date.now()) {
  if (suspiciousCallLive(phone)) return { ...hold, clockStartedAt: null };
  if (hold.clockStartedAt == null) return { ...hold, clockStartedAt: now };
  return hold;
}

export function holdStatus(hold, phone, now = Date.now(), speed = 1) {
  if (suspiciousCallLive(phone) || hold.clockStartedAt == null) {
    return { phase: 'waiting-call', remainingMs: hold.minutes * MIN };
  }
  const elapsed = (now - hold.clockStartedAt) * speed;
  const remainingMs = Math.max(0, hold.minutes * MIN - elapsed);
  return { phase: remainingMs === 0 ? 'ready' : 'countdown', remainingMs };
}
