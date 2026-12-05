const CACHE_NAME = "bbs-ios-v5";
const ASSETS = ["./", "./index.html", "./manifest.json", "./icon-180.png"];
self.addEventListener("install", e => {
  e.waitUntil(caches.open(CACHE_NAME).then(c => c.addAll(ASSETS)).then(() => self.skipWaiting()));
});
self.addEventListener("activate", e => {
  e.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => k !== CACHE_NAME).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener("fetch", e => {
  if (e.request.url.includes("map.baidu.com")) return;
  e.respondWith(caches.match(e.request).then(r => r || fetch(e.request)));
});
