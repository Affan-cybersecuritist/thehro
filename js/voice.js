// What Thehro says out loud, in English, Hindi and Tamil, using the phone's own
// text-to-speech voices (nothing is sent to a server).
// The Hindi and Tamil lines were written for this prototype and should be checked by a native speaker.

export const LANGS = {
  en: { label: 'English', tag: 'en-IN' },
  hi: { label: 'हिन्दी', tag: 'hi-IN' },
  ta: { label: 'தமிழ்', tag: 'ta-IN' },
};

const CALL = {
  unknown: {
    en: 'You are on a call with someone who is not in your contacts.',
    hi: 'आप ऐसे नंबर से बात कर रहे हैं जो आपके कॉन्टैक्ट में नहीं है।',
    ta: 'உங்கள் தொடர்புகளில் இல்லாத ஒருவருடன் நீங்கள் பேசிக்கொண்டிருக்கிறீர்கள்.',
  },
  internet: {
    en: 'You are on a WhatsApp or internet call.',
    hi: 'आप व्हाट्सऐप या इंटरनेट कॉल पर हैं।',
    ta: 'நீங்கள் வாட்ஸ்அப் அல்லது இணைய அழைப்பில் இருக்கிறீர்கள்.',
  },
  ended: {
    en: 'The call has ended.',
    hi: 'कॉल खत्म हो गई है।',
    ta: 'அழைப்பு முடிந்துவிட்டது.',
  },
};

export function holdScript(lang, { name, amount, helper, minutes, callKind }) {
  const call = (CALL[callKind] || CALL.ended)[lang];
  const amt = Math.round(amount);
  if (lang === 'hi') {
    return `${name} जी, ${amt} रुपये का यह पेमेंट रोका गया है। ${call} पुलिस, बैंक या RBI कभी फ़ोन पर पैसे नहीं माँगते। पहले फ़ोन रखिए। कॉल खत्म होने के ${minutes} मिनट बाद, अगर आप चाहें, तो पैसे भेज सकते हैं। या ${helper} से पूछिए।`;
  }
  if (lang === 'ta') {
    return `${name}, ${amt} ரூபாய் பணம் அனுப்புவது நிறுத்தி வைக்கப்பட்டுள்ளது. ${call} காவல்துறை, வங்கி அல்லது RBI ஒருபோதும் தொலைபேசியில் பணம் கேட்பதில்லை. முதலில் அழைப்பைத் துண்டியுங்கள். அழைப்பு முடிந்து ${minutes} நிமிடங்கள் கழித்து, நீங்கள் விரும்பினால் பணம் அனுப்பலாம். அல்லது ${helper}-இடம் கேளுங்கள்.`;
  }
  return `${name}, this payment of ${amt} rupees is on hold. ${call} Police, banks and the RBI never ask you to send money on a call. Put the phone down first. ${minutes} minutes after the call ends, you can pay if you still want to. Or ask ${helper}.`;
}

export function blockScript(lang, { name }) {
  if (lang === 'hi') return `${name} जी, रुकिए। QR कोड स्कैन करने से सिर्फ़ पैसे जाते हैं, आते नहीं। पैसे लेने के लिए कभी PIN नहीं डालना होता।`;
  if (lang === 'ta') return `${name}, நில்லுங்கள். QR குறியீட்டை ஸ்கேன் செய்தால் பணம் போகும், வராது. பணம் பெற PIN தேவையில்லை.`;
  return `${name}, stop. Scanning a QR code only sends money, it never brings money in. You never need your PIN to receive money.`;
}

export function checkScript(lang, { name, amount }) {
  const amt = Math.round(amount);
  if (lang === 'hi') return `${name} जी, ${amt} रुपये भेजने से पहले एक बार देख लीजिए। नीचे लिखी बातें धोखे की निशानी हो सकती हैं।`;
  if (lang === 'ta') return `${name}, ${amt} ரூபாய் அனுப்பும் முன் ஒரு முறை பாருங்கள். கீழே உள்ளவை மோசடியின் அறிகுறிகளாக இருக்கலாம்.`;
  return `${name}, before you send ${amt} rupees, take a look. The points below can be signs of a scam.`;
}

export const HOLD_HEADLINE = {
  en: 'Put the phone down first.',
  hi: 'पहले फ़ोन रखिए, फिर पेमेंट।',
  ta: 'முதலில் அழைப்பைத் துண்டியுங்கள்.',
};

export function speak(text, lang) {
  // The Android app's WebView has no voice of its own, so it lends the phone's.
  if (globalThis.ThehroAndroid) { const why = globalThis.ThehroAndroid.speak(text, lang); return why ? { ok: false, why } : { ok: true }; }
  if (!('speechSynthesis' in globalThis)) return { ok: false, why: 'This browser cannot speak.' };
  const tag = LANGS[lang].tag;
  const voices = speechSynthesis.getVoices();
  const voice = voices.find((v) => v.lang === tag) || voices.find((v) => v.lang && v.lang.startsWith(lang));
  if (!voice && lang !== 'en' && voices.length) {
    return { ok: false, why: `No ${LANGS[lang].label} voice is installed on this device. Add one in the phone's text-to-speech settings.` };
  }
  speechSynthesis.cancel();
  const u = new SpeechSynthesisUtterance(text);
  u.lang = tag;
  if (voice) u.voice = voice;
  u.rate = 0.92;
  speechSynthesis.speak(u);
  return { ok: true };
}
