/**
 * Pure helpers of browser notifications (Web Push). Nothing here touches `window`, so it is unit-tested; the parts that do live in
 * `client.ts`.
 */

/** Where the service worker is served from: a static file at the root, so its scope is the whole site. */
export const SERVICE_WORKER_URL = "/sw.js";

/** The only thing kept in the browser about the subscription: the API's id of this browser's device (not a credential). */
export const DEVICE_STORAGE_KEY = "school.webpush.device";

export type BrowserPermission = "default" | "granted" | "denied";

export type BrowserPushState =
  /** The server has browser push switched off (no VAPID keys): show nothing. */
  | "hidden"
  /** This browser cannot do it (no service worker, push or notifications; on an iPhone, the site is not on the Home Screen). */
  | "unsupported"
  /** The person blocked notifications for this site in the browser: only the browser's settings can undo it. */
  | "blocked"
  | "off"
  | "on";

/** What the card shows, from what the server and the browser say. */
export function browserPushState(input: {
  serverEnabled: boolean | undefined;
  supported: boolean;
  permission: BrowserPermission;
  subscribed: boolean;
}): BrowserPushState {
  if (!input.serverEnabled) return "hidden";
  if (!input.supported) return "unsupported";
  if (input.permission === "denied") return "blocked";
  return input.permission === "granted" && input.subscribed ? "on" : "off";
}

/** The VAPID public key (base64url) as the bytes `pushManager.subscribe` wants. */
export function urlBase64ToBytes(value: string): Uint8Array<ArrayBuffer> {
  const padded = value.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(value.length / 4) * 4, "=");
  const raw = atob(padded);
  const bytes = new Uint8Array(new ArrayBuffer(raw.length));
  for (let i = 0; i < raw.length; i += 1) bytes[i] = raw.charCodeAt(i);
  return bytes;
}

/** base64url without padding, as the API expects the subscription's keys. */
export function bytesToUrlBase64(bytes: ArrayBuffer | Uint8Array): string {
  const view = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  let binary = "";
  for (const byte of view) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

/** "Firefox on Linux": a short label for the device list, from the user agent (nothing else of it is kept). */
export function describeBrowser(userAgent: string): string {
  const ua = userAgent || "";
  const browser = /Edg\//.test(ua)
    ? "Edge"
    : /OPR\/|Opera/.test(ua)
      ? "Opera"
      : /SamsungBrowser\//.test(ua)
        ? "Samsung Internet"
        : /Firefox\/|FxiOS\//.test(ua)
          ? "Firefox"
          : /Chrome\/|CriOS\//.test(ua)
            ? "Chrome"
            : /Safari\//.test(ua)
              ? "Safari"
              : "Browser";
  const os = /Android/.test(ua)
    ? "Android"
    : /iPhone|iPad|iPod/.test(ua)
      ? "iOS"
      : /Windows/.test(ua)
        ? "Windows"
        : /Mac OS X|Macintosh/.test(ua)
          ? "macOS"
          : /CrOS/.test(ua)
            ? "ChromeOS"
            : /Linux|X11/.test(ua)
              ? "Linux"
              : null;
  return os ? `${browser} on ${os}` : browser;
}

/** The body of `POST /me/push-devices` for a subscription (`PushSubscription.toJSON()`), or null when it lacks what the API needs. */
export function registrationBody(
  subscription: { endpoint?: string; keys?: Record<string, string> },
  extra: { deviceModel: string; locale: string },
): {
  platform: "WEB";
  provider: "WEBPUSH";
  token: string;
  deviceModel: string;
  locale: string;
  webPush: { p256dh: string; auth: string };
} | null {
  const { endpoint, keys } = subscription;
  if (!endpoint || !keys?.p256dh || !keys.auth) return null;
  return {
    platform: "WEB",
    provider: "WEBPUSH",
    token: endpoint,
    deviceModel: extra.deviceModel.slice(0, 64),
    locale: extra.locale,
    webPush: { p256dh: keys.p256dh, auth: keys.auth },
  };
}

/** The id of a notification the service worker opened the inbox for (`/notifications?open={id}`), if it is well formed. */
export function openRequestId(value: string | null | undefined): string | null {
  return value && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value) ? value : null;
}
