self.addEventListener('push', event => {
  event.waitUntil((async () => {
    let title = 'Promemoria del Growth Hub';
    let tag = 'growth-hub';
    try {
      const sub = await self.registration.pushManager.getSubscription();
      if (sub) {
        const response = await fetch('/growth-hub/push/notice', {
          method:'POST', credentials:'omit', cache:'no-store', signal:AbortSignal.timeout(3500),
          headers:{'Content-Type':'application/json'}, body:JSON.stringify({endpoint:sub.endpoint})
        });
        if (response.ok) { const notice = await response.json(); title = notice.title || title; tag = notice.tag || title; }
      }
    } catch { /* The notification must still be visible offline. */ }
    await self.registration.showNotification('Chewbecca Studio', {
      body:title, icon:'/hub/icon-192.png', tag
    });
  })());
});
self.addEventListener('notificationclick', event => {
  event.notification.close();
  event.waitUntil((async () => {
    const windows = await self.clients.matchAll({type:'window', includeUncontrolled:true});
    const hub = windows.find(w => new URL(w.url).pathname.startsWith('/hub/'));
    return hub ? hub.focus() : self.clients.openWindow('/hub/index.html');
  })());
});
