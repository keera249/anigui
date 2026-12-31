const CACHE_NAME = 'ema-shell-v2';
const APP_SHELL = [
  '/',
  '/app',
  '/index.html',
  '/manifest.json',
  '/icons/icon-192.png',
  '/icons/icon-512.png',
  '/icons/apple-touch-icon.png',
];

const BYPASS_HOST_PATTERNS = [
  'workers.dev',
  'firebasedatabase.app',
  'identitytoolkit.googleapis.com',
  'securetoken.googleapis.com',
  'graphql.anilist.co',
  'api.github.com',
  'api.subdl.com',
  'api.aniskip.com',
  'v3-cinemeta.strem.io',
  'themoviedb.vidsrc.su',
];

const BYPASS_PATH_PATTERNS = [
  '/api/',
  '/login',
  '/state/',
  '/social/',
  '/friends/',
  '/recommendations/',
  '/watchparty/',
  '/profile/',
  '/admin/',
  '/health',
];

const MEDIA_EXT_RE = /\.(m3u8|ts|m4s|mp4|mkv|webm|vtt|srt|aac|mp3)(\?|$)/i;

function shouldBypass(request, url) {
  if (request.method !== 'GET') return true;
  if (url.protocol !== 'http:' && url.protocol !== 'https:') return true;
  if (MEDIA_EXT_RE.test(url.pathname)) return true;
  if (BYPASS_HOST_PATTERNS.some((h) => url.hostname.includes(h))) return true;
  if (BYPASS_PATH_PATTERNS.some((p) => url.pathname.startsWith(p))) return true;
  if (url.origin !== self.location.origin) return true;
  return false;
}

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then((cache) => cache.addAll(APP_SHELL).catch(() => undefined))
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) =>
        Promise.all(
          keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)),
        ),
      )
      .then(() => self.clients.claim()),
  );
});

self.addEventListener('fetch', (event) => {
  let url;
  try {
    url = new URL(event.request.url);
  } catch {
    return;
  }
  if (shouldBypass(event.request, url)) {
    return;
  }

  // SPA navigation: network-first with cached shell fallback
  if (event.request.mode === 'navigate') {
    event.respondWith(
      fetch(event.request)
        .then((response) => {
          if (response.ok) {
            const copy = response.clone();
            caches.open(CACHE_NAME).then((cache) => cache.put('/index.html', copy));
          }
          return response;
        })
        .catch(() => caches.match('/index.html')),
    );
    return;
  }

  // Static same-origin assets: stale-while-revalidate
  event.respondWith(
    caches.match(event.request).then((cached) => {
      const networkFetch = fetch(event.request)
        .then((response) => {
          if (response && response.ok && response.type === 'basic') {
            const copy = response.clone();
            caches.open(CACHE_NAME).then((cache) => cache.put(event.request, copy));
          }
          return response;
        })
        .catch(() => cached);
      return cached || networkFetch;
    }),
  );
});
