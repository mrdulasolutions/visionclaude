// Service worker do VisionClaude PWA — shell offline-first, resto network-first.
const CACHE = 'visionclaude-pwa-v2'
const SHELL = ['/phone', '/manifest.webmanifest']

self.addEventListener('install', (e) => {
  e.waitUntil(
    caches.open(CACHE).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting())
  )
})

self.addEventListener('activate', (e) => {
  e.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  )
})

self.addEventListener('fetch', (e) => {
  const url = new URL(e.request.url)
  if (e.request.method !== 'GET' || url.origin !== self.location.origin) return
  if (url.pathname.startsWith('/ws') || url.pathname.startsWith('/files/')) return
  e.respondWith(
    fetch(e.request)
      .then((resp) => {
        const copy = resp.clone()
        caches.open(CACHE).then((c) => c.put(e.request, copy)).catch(() => {})
        return resp
      })
      .catch(() => caches.match(e.request).then((r) => r || caches.match('/phone')))
  )
})