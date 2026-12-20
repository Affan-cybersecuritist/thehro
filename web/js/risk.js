// Thehro's risk check. Every point comes from something the phone can see right now,
// and every point is shown to the user with its reason. No hidden model, no server.
//
import { formatINR } from './upi.js';

// Levels (same as the Android engine, app/src/main/java/app/thehro/core/RiskEngine.kt):
//   clear  (< 15)   pay straight away through your UPI app
//   check  (15-44)  one screen of plain reasons, read aloud, then you decide
//   hold   (>= 45)  the payment waits: while the call is live, and for HOLD_MINUTES after it ends
//   block           a QR code scanned "to receive money" (QR codes only ever send money)

export const LEVELS = { CHECK: 15, HOLD: 45 };

export const HOLD_MINUTES = { normal: 30, large: 60 };
export const LARGE_AMOUNT = 50000; // matches the RBI proposal's trusted-person threshold
// A call that ended this recently still counts: scammers hang up, send the UPI ID and say "pay before I call back".
export const RECENT_CALL_MINUTES = 30;
// Distinct Thehro users before a report holds payments; one or two are only a hint.
export const REPORTS_CONFIRMED = 3;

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
const IMPERSONATION = /rbi|reserve ?bank|police|cbi|customs|cyber ?cell|narcotic|income ?tax|refund|kyc|court|digital ?arrest|govt|government|customer ?care|help ?desk|helpline|support ?team|kbc|lottery|courier|fedex|electricity ?(?:board|office)|army|trai|sbi ?(?:care|support|kyc)/i;
const RECEIVE_TRAP = /\b(?:receive|refund|cash\s*back|prize|reward|lottery|winning|claim|bonus)\b/i;

// UPI handles of real apps and banks. A handle dressed up to look like one (@sbirefund, @paytmhelp) is a warning sign;
// a handle Thehro simply doesn't know is not. Same list as Android's UpiHandles.
const KNOWN_HANDLES = new Set(('ybl ibl axl okaxis okhdfcbank okicici oksbi okbizaxis okbizicici okbizsbi okbizhdfcbank paytm ptyes ptaxis pthdfc ptsbi pz apl yapl rapl upi ' +
  'sbi icici hdfcbank hdfcbankjd payzapp axisbank axisb kotak kmbl idfcbank idfcfirst indus yesbank yesbankltd yesg waaxis wahdfcbank wasbi waicici ' +
  'jupiteraxis fbl federal freecharge mobikwik ikwik airtel airtelpaymentsbank jio jiopay abfspay barodampay cnrb pnb unionbank uboi unionbankofindia ' +
  'centralbank cbin boi bandhan aubank dbs citi citigold hsbc sc rbl dlb equitas timecosmos tapicici naviaxis slice superyes ratn pingpay kbl iob ' +
  'indianbank idbi idbibank ucobank psb mahb utbi cmsidfc kvb tjsb sib csbpay cub dcb esaf ujjivan suryoday finobank fino nsdl postbank ippb ' +
  'kaypay amazonpay apay cred axisbiz okpay groww shriramhdfcbank niyoicici fam mairtel tmb bom vijb allbank corp syndicate obc andb').split(' '));
const HANDLE_BRAND = /sbi|hdfc|icici|axis|kotak|paytm|phonepe|gpay|googlepay|bhim|npci|rbi|yesbank|airtel|jio|amazon|canara|baroda|pnb/;
const HANDLE_OFFICIAL = /refund|kyc|support|help|care|service|official|verify|reward|cashback|prize|lottery|gov|police|cbi|customs|court|claim|bonus|secure/;
export function isLookAlikeHandle(handle = '') {
  const h = handle.trim().toLowerCase();
  return !KNOWN_HANDLES.has(h) && (HANDLE_BRAND.test(h) || HANDLE_OFFICIAL.test(h));
}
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
  const handle = (payment.vpa.split('@')[1] || '').toLowerCase();
  if (!known && isLookAlikeHandle(handle)) add('lookalike-handle', 15, `"@${handle}" looks made up to sound like a bank or an official service. Real UPI IDs end in plain handles like @ybl, @okaxis, @paytm or @oksbi; check the ID with the person before paying.`, { handle });
  const lookalike = known ? null : (history || []).find((h) => swapped(h, payment));
  if (lookalike) add('qr-swap', 35, `This looks like ${lookalike.name || lookalike.vpa}, who you paid before at ${lookalike.vpa}, but the money would go to ${payment.vpa}. Scammers paste their own QR sticker over a shop's real one. Ask the person to read out their UPI ID before you pay.`, { was: lookalike.vpa, name: lookalike.name || lookalike.vpa, to: payment.vpa });
  const unusualAmount = usual > 0 && payment.amount >= usual * 3 && payment.amount >= 2000;
  const highAmount = payment.amount >= 10000;
  if (unusualAmount) add('big-amount', 15, `This is much more than you usually send (around ${formatINR(Math.round(usual))}).`, { usual: Math.round(usual) });
  if (highAmount) add('over-10k', 10, 'It is above Rs 10,000.');
  const impersonation = IMPERSONATION.test(`${payment.name || ''} ${payment.vpa.split('@')[0]}`);
  const vpaFromMessage = phone.messageScore >= 0.3 && vpasInText(phone.message).includes(payment.vpa.toLowerCase());
  if (impersonation) add('impersonation', 25, 'The payee name or UPI ID uses an official or refund word (RBI, police, KYC, refund). Banks and government never collect money through a personal UPI ID.');
  if (vpaFromMessage) add('vpa-in-message', 20, 'This UPI ID was sent to you in a message that looks like a scam.');
  const community = phone.communityReports || 0;
  if (community >= REPORTS_CONFIRMED) add('community', 40, `${community} Thehro users reported this UPI ID as a scam.`, { n: community });
  else if (community > 0) add('community-few', 20, `${community} Thehro user${community === 1 ? '' : 's'} reported this UPI ID as a scam. A few reports can be a mistake; check before paying.`, { n: community });
  if (RECEIVE_TRAP.test(payment.note || '')) add('receive-trap', 35, 'This payment says it is a refund, prize or money for you. Scanning a QR and entering your PIN only ever sends money away.');
  if (phone.payeeIsCaller) add('payee-is-caller', 30, 'This UPI ID belongs to the unknown number that called you. Paying someone because a stranger asked on a call is how most UPI scams run.');
  if (phone.screenRecorded) add('screen', 30, 'Your screen is being shared or recorded.');
  if (phone.remoteApp) add('remote', 20, `${phone.remoteApp} can let another person see or control your screen.`, { remoteApp: phone.remoteApp });

  const hour = new Date(now).getHours();
  if (hour >= 23 || hour < 6) add('late', 5, 'It is late at night.');

  if (phone.messageScore >= 0.8) add('scam-words', 25, 'A message you got recently reads like a scam script.');
  else if (phone.messageScore >= 0.65) add('odd-words', 10, 'A message you got recently has some words scammers use.');

  const messageWarning = phone.messageScore >= 0.3;
  const callActive = suspiciousCallLive(phone);
  const recent = !callActive && phone.recentCall && now - phone.recentCall.endedAt >= 0 && now - phone.recentCall.endedAt <= RECENT_CALL_MINUTES * MIN ? phone.recentCall : null;
  // What the user said about the caller ("asks me to pay", "says police") still counts right after hang-up.
  const answers = callActive || recent ? (phone.callAnswers || []) : [];
  if (answers.includes('asks-pay')) add('caller-asks-pay', 25, 'You said the caller is asking you to make this payment.');
  if (answers.includes('authority')) add('caller-authority', 25, 'You said the caller claims to be police, a bank, RBI or another authority.');
  if (answers.includes('stay-on')) add('caller-stay-on', 20, 'You said the caller told you not to hang up or tell anyone.');
  const callReports = callActive ? (phone.call.reports || 0) : recent ? (recent.reports || 0) : 0;
  const independentWarning = Boolean(lookalike) || !known || unusualAmount || highAmount || messageWarning || phone.screenRecorded || Boolean(phone.remoteApp) ||
    impersonation || vpaFromMessage || answers.length > 0 || community > 0 || Boolean(phone.payeeIsCaller) || callReports >= REPORTS_CONFIRMED;
  if ((callActive || recent) && independentWarning && phone.messageFromCaller)
    add('message-from-caller', 20, 'The message with this payment came from the number that called you. Call, then message, then pay is how most UPI scams run.');
  if (recent && independentWarning && recent.trust !== 'trusted') {
    const ago = Math.max(0, Math.floor((now - recent.endedAt) / MIN));
    const when = ago < 1 ? 'just now' : `${ago} minute${ago === 1 ? '' : 's'} ago`;
    const saved = recent.trust === 'saved';
    if (callReports >= REPORTS_CONFIRMED) add('call-reported', 35, `${callReports} Thehro users reported the number that called you ${when} as a scam.`, { n: callReports, ago });
    add(saved ? 'recent-call-saved' : 'recent-call', saved ? 10 : 25,
      `${saved ? (recent.label || 'A saved contact') : "A number you haven't saved"} called you ${when}. Scammers often hang up, send a UPI ID or QR, and say pay before they call back.`, { ago });
    if (recent.minutes >= 10) add('call-long', 10, `That call lasted ${recent.minutes} minutes.`, { mins: recent.minutes, ended: true });
  }
  if (callActive && independentWarning) {
    if (callReports >= REPORTS_CONFIRMED) add('call-reported', 35, `${callReports} Thehro users reported the number you're on a call with as a scam.`, { n: callReports });
    if (phone.call.trust === 'trusted') add('call-trusted', 10, `You're on a call with ${phone.call.label || 'someone you trust'}, who you picked in Thehro. If they are the one asking for this payment, make sure it's really them.`);
    else if (phone.call.trust === 'saved') add('call-saved', 20, `You're on a call with ${phone.call.label || 'a saved contact'} while paying someone with warning signs. Accounts and SIMs get hijacked, so check before paying.`);
    else add('call-context', 30, "You're on a call while paying someone with warning signs. A call alone isn't a scam, but scammers keep people on the phone while they pay.");
    if (phone.call.international) add('call-international', 10, 'The call is from an international number.');
    if (messageWarning && phone.call.startedAt && phone.messageAt && phone.messageAt >= phone.call.startedAt - 5 * MIN)
      add('message-during-call', 15, 'A warning message arrived around the time of this call. Scammers often send fake notices while they keep you on the line.');
    if (phone.call.savedContact === false) add('call-unknown', 10, "The caller's number is not saved in your contacts.");
    if (mins >= 10) add('call-long', 10, `The call has continued for ${mins} minutes while you review a flagged payment.`, { mins });
    if (mins >= 30) add('call-very-long', 10, 'The call is unusually long while this payment has other warning signals.');
  }

  const score = Math.min(100, Math.max(0, reasons.reduce((s, r) => s + r.points, 0)));
  const level = score >= LEVELS.HOLD ? 'hold' : score >= LEVELS.CHECK ? 'check' : 'clear';
  const holdMinutes = level === 'hold' ? (payment.amount >= LARGE_AMOUNT || reasons.some((r) => r.id === 'call-reported') ? HOLD_MINUTES.large : HOLD_MINUTES.normal) : 0;
  return { level, score, reasons: reasons.filter((r) => r.points > 0), holdMinutes };
}

// The hold clock. It does not run while a suspicious call is live, and it starts
// again from zero if a new suspicious call comes in (scammers call back).
//   hold = { minutes, clockStartedAt: number|null }
// Only a call back restarts the wait: not the user's own call out, and not a call with their trusted person.
export function resetsWait(call = {}) {
  if (call.kind !== 'unknown' && call.kind !== 'internet') return false;
  return !call.outgoing && call.trust !== 'trusted';
}

export function tickHold(hold, phone, now = Date.now()) {
  if (suspiciousCallLive(phone) && (hold.clockStartedAt == null || resetsWait(phone.call))) return { ...hold, clockStartedAt: null };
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

// A call and what followed it, as one story (same points as Android's CallStory): the caller, then each distinct linked step once.
export const STORY_POINTS = { call: 0, sms: 25, scam: 20, qr: 15, link: 15, upi: 15, answer: 15, held: 10, checked: 5, stopped: 0 };

export function storyActive(story, now) {
  return Boolean(story) && (story.endedAt == null || (now - story.endedAt >= 0 && now - story.endedAt <= RECENT_CALL_MINUTES * MIN));
}

export function storyRisk(story) {
  if (!story) return 0;
  const reported = (story.reports || 0) >= REPORTS_CONFIRMED;
  const caller = reported ? 45 : story.trust === 'trusted' ? 0 : story.trust === 'saved' ? 5 : story.internet ? 25 : 20;
  const kinds = [...new Set((story.events || []).map((e) => e.kind))];
  const linked = kinds.reduce((sum, k) => sum + (STORY_POINTS[k] || 0), 0);
  const cap = story.trust === 'unknown' || reported ? 100 : 40;
  return Math.max(0, Math.min(cap, caller + linked));
}

export function storyLevel(score) {
  return score >= 55 ? 'danger' : score >= 30 ? 'careful' : 'calm';
}
