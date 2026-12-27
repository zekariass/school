/*
 * Service worker of browser notifications (Web Push). A static file at a fixed path: no imports, no build step, no secrets, no
 * network requests. It is registered only after a person presses "Turn on browser notifications" (components/notifications/
 * browser-push-card.tsx); nothing registers it on load.
 *
 * What it does:
 *  - push: shows the notification the server sent. The payload is generic (a title, a short body, the notification's id and a
 *    relative app path), never message text or a child's name. A payload that is not what we sent shows nothing.
 *  - notificationclick: opens the notification in the site's own origin and nowhere else. The address is built here from the id
 *    ("/notifications?open={id}", which the inbox resolves like a tap on the item) or, without an id, from a relative path; an
 *    absolute or protocol-relative address is replaced by the inbox.
 * The same rules are tested in lib/web-push/sw.test.ts, which runs this file.
 */
"use strict";

var UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function readPayload(event) {
  try {
    var data = event.data ? event.data.json() : null;
    return data && typeof data === "object" ? data : null;
  } catch {
    return null;
  }
}

function text(value, max) {
  return typeof value === "string" ? value.slice(0, max) : "";
}

/** A same-origin relative path, or null. */
function safePath(value) {
  if (typeof value !== "string" || value.length === 0 || value.length > 2048) return null;
  if (value.charAt(0) !== "/" || value.charAt(1) === "/" || value.indexOf("\\") !== -1) return null;
  if (/[\u0000-\u001f\u007f]/.test(value)) return null;
  return value;
}

/** Where a click on this notification goes (relative to the site). */
function targetFor(data) {
  if (data && typeof data.notificationId === "string" && UUID.test(data.notificationId)) {
    return "/notifications?open=" + data.notificationId;
  }
  return (data && safePath(data.path)) || "/notifications";
}

self.addEventListener("push", function (event) {
  var payload = readPayload(event);
  var title = payload ? text(payload.title, 200) : "";
  if (!title) return;
  var id = payload && typeof payload.notificationId === "string" && UUID.test(payload.notificationId) ? payload.notificationId : null;
  var options = {
    body: text(payload.body, 500),
    data: { notificationId: id, path: safePath(payload.path) },
    requireInteraction: payload.urgent === true,
  };
  // the same notification again replaces the one on screen
  if (id) options.tag = id;
  event.waitUntil(self.registration.showNotification(title, options));
});

self.addEventListener("notificationclick", function (event) {
  event.notification.close();
  var url = new URL(targetFor(event.notification.data), self.location.origin);
  if (url.origin !== self.location.origin) return;
  event.waitUntil(
    self.clients.matchAll({ type: "window", includeUncontrolled: true }).then(function (windows) {
      for (var i = 0; i < windows.length; i++) {
        var client = windows[i];
        if (new URL(client.url).origin === self.location.origin && "focus" in client) {
          return client.focus().then(function (focused) {
            return focused && "navigate" in focused ? focused.navigate(url.href) : undefined;
          }).catch(function () {
            return self.clients.openWindow(url.href);
          });
        }
      }
      return self.clients.openWindow(url.href);
    }),
  );
});
