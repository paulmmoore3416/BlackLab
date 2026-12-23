// Replaces the BlackLab Desktop web app's service worker. Browsers that still have the old one
// fetch this file on their next visit: it deletes the app's offline cache, unregisters itself and
// reloads open tabs so they show the current page.
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (e) => {
  e.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys.map((k) => caches.delete(k)));
    await self.registration.unregister();
    const tabs = await self.clients.matchAll({ type: 'window' });
    tabs.forEach((t) => t.navigate(t.url));
  })());
});
