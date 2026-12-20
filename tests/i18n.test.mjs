import { test } from 'node:test';
import assert from 'node:assert/strict';
import { assess } from '../web/js/risk.js';
import { normalizeLang, t, screenTitle, holdTitleText, reasonText } from '../web/js/i18n.js';

test('normalizeLang falls back to English for unknown codes', () => {
  assert.equal(normalizeLang('en'), 'en');
  assert.equal(normalizeLang('hi'), 'hi');
  assert.equal(normalizeLang('ta'), 'ta');
  assert.equal(normalizeLang('fr'), 'en');
  assert.equal(normalizeLang(undefined), 'en');
});

test('the startup quick guide explains all three flows in each supported language', () => {
  for (const language of ['en', 'hi', 'ta']) {
    for (const key of ['pathHow', 'pathStep1', 'pathStep2', 'pathStep3']) {
      assert.ok(t(language, key).length > 12, `${language} ${key} should be translated`);
    }
  }
});

test('home, login, record, hold, and block strings differ across en, hi, and ta', () => {
  for (const key of ['loginTitle', 'recordTitle', 'scanTileTitle', 'blockTitle', 'readyToPay']) {
    const en = t('en', key);
    const hi = t('hi', key);
    const ta = t('ta', key);
    assert.notEqual(en, hi, `expected Hindi for ${key}`);
    assert.notEqual(en, ta, `expected Tamil for ${key}`);
    assert.notEqual(hi, ta, `expected distinct hi/ta for ${key}`);
  }

  assert.notEqual(holdTitleText('en'), holdTitleText('hi'));
  assert.notEqual(holdTitleText('en'), holdTitleText('ta'));
  assert.notEqual(screenTitle('en', 'home', 'Priya'), screenTitle('hi', 'home', 'Priya'));
  assert.notEqual(screenTitle('en', 'home', 'Priya'), screenTitle('ta', 'home', 'Priya'));
});

test('every risk reason translates to Hindi and Tamil', () => {
  const now = new Date('2026-12-15T01:00:00+05:30').getTime();
  const history = [{ vpa: 'known@okaxis', name: 'Known', amount: 1000 }];
  const phone = {
    call: { kind: 'internet', startedAt: now - 40 * 60000 },
    screenRecorded: true,
    remoteApp: 'AnyDesk',
    messageScore: 0.9,
  };
  const r = assess({ vpa: 'new@okicici', amount: 15000 }, phone, history, now);
  assert.ok(r.reasons.length >= 6);
  for (const reason of r.reasons) {
    const en = reasonText(reason, 'en');
    const hi = reasonText(reason, 'hi');
    const ta = reasonText(reason, 'ta');
    assert.ok(en.length > 0);
    assert.notEqual(hi, en, `expected Hindi translation for ${reason.id}`);
    assert.notEqual(ta, en, `expected Tamil translation for ${reason.id}`);
  }
});

test('the Android note in the demo panel matches what the app reads (WhatsApp previews, no call audio)', () => {
  assert.match(t('en', 'apkNote'), /WhatsApp notification previews/);
  assert.doesNotMatch(t('en', 'apkNote'), /read WhatsApp automatically|Phone testing is still required/);
  for (const language of ['hi', 'ta']) assert.ok(/WhatsApp/.test(t(language, 'apkNote')), `${language} apkNote should be translated`);
});

test('a held payment in the history does not claim a call, since browser payments can be held with no call', () => {
  assert.equal(t('en', 'recordEvents').held, 'Payment held');
  for (const language of ['hi', 'ta']) assert.ok(t(language, 'recordEvents').held.length > 4, `${language} held label should be translated`);
});

test('Hindi and Tamil translate every payment reason the rules can give', async () => {
  const { readFileSync } = await import('node:fs');
  const risk = readFileSync(new URL('../web/js/risk.js', import.meta.url), 'utf8');
  const ids = [...new Set([...risk.matchAll(/add\('([a-z0-9-]+)'/g)].map((m) => m[1]))];
  for (const language of ['hi', 'ta']) {
    for (const id of ids) {
      const text = reasonText({ id, points: 10, text: 'ENGLISH FALLBACK', meta: { n: 2, mins: 5, usual: 1000, ago: 3, handle: 'x', remoteApp: 'AnyDesk', was: 'a@b', name: 'A', to: 'c@d' } }, language);
      assert.notEqual(text, 'ENGLISH FALLBACK', `${language} has no text for ${id}`);
    }
  }
});

test('a call that already ended is described in the past tense in every language', () => {
  const reason = { id: 'call-long', points: 10, text: 'That call lasted 25 minutes.', meta: { mins: 25, ended: true } };
  assert.equal(reasonText(reason, 'en'), 'That call lasted 25 minutes.');
  assert.match(reasonText(reason, 'hi'), /चली/);
  assert.match(reasonText(reason, 'ta'), /நீடித்தது/);
  assert.match(reasonText({ ...reason, meta: { mins: 25 } }, 'en'), /has gone on for 25 minutes/);
});

test('a swapped-QR reason saved before its details were kept still reads in full', () => {
  const old = { id: 'qr-swap', points: 35, text: 'This looks like Ravi Kirana, who you paid before.', meta: { was: 'ravikirana@okaxis' } };
  for (const language of ['en', 'hi', 'ta']) assert.equal(reasonText(old, language), old.text);
});
