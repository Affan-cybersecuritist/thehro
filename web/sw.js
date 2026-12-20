// Keeps Thehro working with no network. It always tries the network first, so a new version shows at once,
// and falls back to the copy saved on the first visit.
const CACHE = 'thehro-v12';
const FILES = ['./', 'index.html', 'css/app.css', 'js/app.js', 'js/risk.js', 'js/upi.js', 'js/release.js', 'js/classifier.js',
  'js/scam_model.js', 'js/voice.js', 'js/i18n.js', 'js/record.js', 'vendor/jsQR.js', 'vendor/qrcode.mjs', 'manifest.webmanifest', 'icons/icon.svg',
  'fonts/mukta-latin-400-normal.woff2', 'fonts/mukta-latin-600-normal.woff2', 'fonts/mukta-latin-700-normal.woff2',
  'fonts/mukta-devanagari-400-normal.woff2', 'fonts/mukta-devanagari-600-normal.woff2', 'fonts/mukta-devanagari-700-normal.woff2',
  'fonts/mukta-malar-tamil-400-normal.woff2', 'fonts/mukta-malar-tamil-700-normal.woff2'];
self.addEventListener('install', (e) => { self.skipWaiting(); e.waitUntil(caches.open(CACHE).then((c) => c.addAll(FILES))); });
self.addEventListener('activate', (e) => e.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim())));
self.addEventListener('fetch', (e) => {
  if (e.request.method !== 'GET') return;
  e.respondWith(fetch(e.request).then((res) => {
    if (res.ok && new URL(e.request.url).origin === location.origin) { const copy = res.clone(); caches.open(CACHE).then((c) => c.put(e.request, copy)); }
    return res;
  }).catch(() => caches.match(e.request)));
});
