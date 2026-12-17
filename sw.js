// Keeps Thehro working with no network: every file it needs is cached on first visit.
const CACHE = 'thehro-v1';
const FILES = ['./', 'index.html', 'css/app.css', 'js/app.js', 'js/risk.js', 'js/upi.js', 'js/release.js', 'js/classifier.js',
  'js/messages.js', 'js/voice.js', 'js/i18n.js', 'vendor/jsQR.js', 'vendor/qrcode.mjs', 'manifest.webmanifest', 'icons/icon.svg',
  'fonts/mukta-latin-400-normal.woff2', 'fonts/mukta-latin-600-normal.woff2', 'fonts/mukta-latin-700-normal.woff2',
  'fonts/mukta-devanagari-400-normal.woff2', 'fonts/mukta-devanagari-600-normal.woff2', 'fonts/mukta-devanagari-700-normal.woff2',
  'fonts/mukta-malar-tamil-400-normal.woff2', 'fonts/mukta-malar-tamil-700-normal.woff2'];
self.addEventListener('install', (e) => e.waitUntil(caches.open(CACHE).then((c) => c.addAll(FILES))));
self.addEventListener('activate', (e) => e.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))));
self.addEventListener('fetch', (e) => e.respondWith(caches.match(e.request).then((hit) => hit || fetch(e.request))));
