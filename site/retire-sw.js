// This address used to host the BlackLab Desktop web app, which installed a service worker.
// Unregister any that's left so returning visitors see this page and not a cached copy of the app.
if ('serviceWorker' in navigator) {
  navigator.serviceWorker.getRegistrations()
    .then((regs) => Promise.all(regs.map((r) => r.unregister())))
    .catch(() => {});
}
