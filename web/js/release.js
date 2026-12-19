// Pairing and the 6-digit release code.
//
// When a parent pairs Thehro with a trusted person, both phones store one random secret.
// For a held payment, the trusted person's phone computes
//   HMAC-SHA256(secret, "id|upi-id|amount")  ->  6 digits (HOTP-style truncation, RFC 4226)
// and the parent's phone computes the same thing to check it. The help request link carries
// only the payment summary, never the secret, so a scammer who sees the link cannot make a code.

const enc = new TextEncoder();
const subtle = () => globalThis.crypto.subtle;

export function newSecret() {
  const bytes = new Uint8Array(20);
  globalThis.crypto.getRandomValues(bytes);
  return toB64url(bytes);
}

export function newRequestId() {
  const bytes = new Uint8Array(6);
  globalThis.crypto.getRandomValues(bytes);
  return toB64url(bytes);
}

export async function releaseCode(secret, request) {
  const key = await subtle().importKey('raw', fromB64url(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  const message = `${request.id}|${request.vpa}|${Number(request.amount).toFixed(2)}`;
  const mac = new Uint8Array(await subtle().sign('HMAC', key, enc.encode(message)));
  const offset = mac[mac.length - 1] & 0x0f;
  const bin = ((mac[offset] & 0x7f) << 24) | (mac[offset + 1] << 16) | (mac[offset + 2] << 8) | mac[offset + 3];
  return String(bin % 1_000_000).padStart(6, '0');
}

export async function checkCode(secret, request, typed) {
  const digits = String(typed || '').replace(/\D/g, '');
  if (digits.length !== 6) return false;
  return digits === (await releaseCode(secret, request));
}

export function encodePayload(obj) {
  return toB64url(enc.encode(JSON.stringify(obj)));
}

export function decodePayload(text) {
  try {
    return JSON.parse(new TextDecoder().decode(fromB64url(text)));
  } catch {
    return null;
  }
}

export function toB64url(bytes) {
  let bin = '';
  for (const b of bytes) bin += String.fromCharCode(b);
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function fromB64url(text) {
  const b64 = String(text).replace(/-/g, '+').replace(/_/g, '/');
  const bin = atob(b64 + '='.repeat((4 - (b64.length % 4)) % 4));
  return Uint8Array.from(bin, (c) => c.charCodeAt(0));
}
