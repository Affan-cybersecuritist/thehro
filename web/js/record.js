// The tamper-proof record: every hold, release, cancel and block is added to a list where each
// entry carries the SHA-256 of the one before it. Change any old entry, and every hash after it
// stops matching, so the change shows. It is a hash chain kept on the phone, not a blockchain
// or a coin: there is no network, token or mining.

const GENESIS = '0'.repeat(64);

function line(e) {
  return [e.i, e.at, e.event, e.vpa, Number(e.amount || 0).toFixed(2), e.note || '', e.prev].join('|');
}

async function sha256(text) {
  const buf = await globalThis.crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

export async function append(log, { event, vpa, amount, note, at = Date.now() }) {
  const prev = log.length ? log[log.length - 1].hash : GENESIS;
  const entry = { i: log.length, at, event, vpa, amount: Number(amount || 0), note: note || '', prev };
  entry.hash = await sha256(line(entry));
  return [...log, entry];
}

// Returns { ok: true } or { ok: false, badAt } with the first entry that does not match.
export async function verify(log) {
  let prev = GENESIS;
  for (let k = 0; k < log.length; k++) {
    const e = log[k];
    if (e.i !== k || e.prev !== prev || (await sha256(line(e))) !== e.hash) return { ok: false, badAt: k };
    prev = e.hash;
  }
  return { ok: true };
}
