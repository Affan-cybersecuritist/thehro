// Thehro's risk check. Every point comes from something the phone can see right now,
// and every point is shown to the user with its reason. No hidden model, no server.
//
import { formatINR } from './upi.js';

// Levels:
//   clear  (< 30)   pay straight away through your UPI app
//   check  (30-59)  one screen of plain reasons, read aloud, then you decide
//   hold   (>= 60)  the payment waits: while the call is live, and for HOLD_MINUTES after it ends
//   block           a QR code scanned "to receive money" (QR codes only ever send money)

export const LEVELS = { CHECK: 30, HOLD: 60 };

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

// A live call counts if it is from a number not in contacts, or any internet call
// (WhatsApp, Skype), because "digital arrest" calls mostly come over video apps.
export function suspiciousCallLive(phone) {
  return phone.call.kind === 'unknown' || phone.call.kind === 'internet';
}

export function callMinutes(phone, now) {
  if (!phone.call.startedAt || phone.call.kind === 'none') return 0;
  return Math.max(0, Math.floor((now - phone.call.startedAt) / MIN));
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

  if (phone.call.kind === 'unknown') add('call-unknown', 30, 'You are on a call with a number that is not in your contacts.');
  if (phone.call.kind === 'internet') add('call-internet', 25, 'You are on a WhatsApp or other internet call.');
  if (suspiciousCallLive(phone) && mins >= 10) add('call-long', 15, `The call has gone on for ${mins} minutes.`, { mins });
  if (suspiciousCallLive(phone) && mins >= 30) add('call-very-long', 10, 'Scam callers often keep people on the line for hours.');

  if (phone.screenRecorded) add('screen', 30, 'Your screen is being shared or recorded.');
  if (phone.remoteApp) add('remote', 20, `${phone.remoteApp} is on this phone. It lets another person see and control your screen.`, { remoteApp: phone.remoteApp });

  if (!known) add('new-payee', 15, 'You have never paid this UPI ID before.');
  if (usual > 0 && payment.amount >= usual * 3 && payment.amount >= 2000) {
    add('big-amount', 15, `This is much more than you usually send (around ${formatINR(Math.round(usual))}).`, { usual: Math.round(usual) });
  }
  if (payment.amount >= 10000) add('over-10k', 10, 'It is above Rs 10,000, where most money is lost.');

  const hour = new Date(now).getHours();
  if (hour >= 23 || hour < 6) add('late', 5, 'It is late at night.');

  if (phone.messageScore >= 0.8) add('scam-words', 25, 'A message you got recently reads like a scam script.');
  else if (phone.messageScore >= 0.65) add('odd-words', 10, 'A message you got recently has some words scammers use.');

  if (known && !suspiciousCallLive(phone)) add('known', -20, 'You have paid this person before.');

  const score = Math.max(0, reasons.reduce((s, r) => s + r.points, 0));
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
