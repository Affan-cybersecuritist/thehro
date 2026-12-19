// Reading and writing UPI payment links, and showing rupee amounts the Indian way.

const rupee = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 2 });

export function formatINR(amount) {
  return 'Rs ' + rupee.format(Number(amount) || 0);
}

// "₹48,000" for display; formatINR is for speech and plain text.
export function showINR(amount) {
  return '₹' + rupee.format(Number(amount) || 0);
}

// A UPI QR code holds a link like
// upi://pay?pa=someone@okbank&pn=Some%20One&am=500&cu=INR&tn=note
export function parseUpi(text) {
  if (typeof text !== 'string') return null;
  const trimmed = text.trim();
  if (!/^upi:\/\/pay\?/i.test(trimmed)) return null;
  const params = new URLSearchParams(trimmed.slice(trimmed.indexOf('?') + 1));
  const vpa = (params.get('pa') || '').trim().toLowerCase();
  if (!isVpa(vpa)) return null;
  const amount = params.get('am');
  return {
    vpa,
    name: (params.get('pn') || '').trim() || vpa,
    amount: amount && !Number.isNaN(Number(amount)) ? Number(amount) : null,
    note: params.get('tn') || '',
  };
}

export function isVpa(text) {
  return /^[a-z0-9._-]{2,256}@[a-z][a-z0-9.-]{1,63}$/i.test(String(text || '').trim());
}

// The link Thehro hands to the user's own UPI app once a payment is cleared.
// On Android, opening it shows the "pay with" app chooser (GPay, PhonePe, Paytm, BHIM...).
export function buildUpiLink({ vpa, name, amount, note }) {
  const params = new URLSearchParams();
  params.set('pa', vpa);
  if (name) params.set('pn', name);
  if (amount) params.set('am', Number(amount).toFixed(2));
  params.set('cu', 'INR');
  if (note) params.set('tn', note);
  return 'upi://pay?' + params.toString().replace(/\+/g, '%20');
}
