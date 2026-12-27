"use client";

import { getBrowserApi } from "@/lib/api-client";
import { ApiRequestError, ensureOk, unwrap } from "@/lib/api-error";
import {
  DEVICE_STORAGE_KEY,
  SERVICE_WORKER_URL,
  describeBrowser,
  registrationBody,
  urlBase64ToBytes,
  type BrowserPermission,
} from "./browser";

/**
 * The browser half of Web Push. Everything here runs only after the person pressed a button on the notification settings page
 * (`enableBrowserPush`) or at sign-out / "turn off" (`disableBrowserPush`): the service worker is never registered on load.
 * The subscription (its endpoint is a capability, like a push token) goes straight to the API through the BFF and is kept
 * nowhere in the page: only the API's device id is stored (`DEVICE_STORAGE_KEY`), so the device can be removed again.
 */

export function browserSupportsPush(): boolean {
  return (
    typeof window !== "undefined" &&
    "serviceWorker" in navigator &&
    "PushManager" in window &&
    "Notification" in window
  );
}

export function browserPermission(): BrowserPermission {
  return typeof Notification === "undefined" ? "denied" : Notification.permission;
}

/** The API's id of this browser's device, if this browser registered one. */
export function storedBrowserDeviceId(): string | null {
  return readStoredDeviceId();
}

function readStoredDeviceId(): string | null {
  try {
    return window.localStorage.getItem(DEVICE_STORAGE_KEY);
  } catch {
    return null;
  }
}

function storeDeviceId(id: string | null): void {
  try {
    if (id) window.localStorage.setItem(DEVICE_STORAGE_KEY, id);
    else window.localStorage.removeItem(DEVICE_STORAGE_KEY);
  } catch {
    // a private window: the device is then removed by the list in the settings or when the session ends
  }
}

/** The service worker's registration, only if one exists (never creates one). */
async function existingRegistration(): Promise<ServiceWorkerRegistration | undefined> {
  if (!browserSupportsPush()) return undefined;
  try {
    return await navigator.serviceWorker.getRegistration(SERVICE_WORKER_URL);
  } catch {
    return undefined;
  }
}

/** Whether this browser has a push subscription for this site now. */
export async function hasBrowserSubscription(): Promise<boolean> {
  const registration = await existingRegistration();
  if (!registration) return false;
  try {
    return (await registration.pushManager.getSubscription()) !== null;
  } catch {
    return false;
  }
}

export type EnableResult = "enabled" | "denied" | "unsupported" | "failed";

/**
 * "Turn on browser notifications": asks the browser for permission (this press is the only place that does), registers the
 * service worker, subscribes with the server's VAPID public key and registers the subscription with the API. A subscription
 * the API refused is dropped again so nothing is left behind.
 */
export async function enableBrowserPush(vapidPublicKey: string, locale: string): Promise<EnableResult> {
  if (!browserSupportsPush()) return "unsupported";
  const permission = await Notification.requestPermission();
  if (permission !== "granted") return "denied";
  let subscription: PushSubscription | null = null;
  try {
    const registration = await navigator.serviceWorker.register(SERVICE_WORKER_URL, { scope: "/" });
    await navigator.serviceWorker.ready;
    subscription =
      (await registration.pushManager.getSubscription()) ??
      (await registration.pushManager.subscribe({
        userVisibleOnly: true,
        applicationServerKey: urlBase64ToBytes(vapidPublicKey),
      }));
    const body = registrationBody(subscription.toJSON() as { endpoint?: string; keys?: Record<string, string> }, {
      deviceModel: describeBrowser(navigator.userAgent),
      locale,
    });
    if (!body) throw new Error("incomplete subscription");
    const device = unwrap(await getBrowserApi().POST("/api/v1/me/push-devices", { body }));
    storeDeviceId(device.id);
    return "enabled";
  } catch {
    await subscription?.unsubscribe().catch(() => undefined);
    return "failed";
  }
}

/**
 * Turns browser notifications off for this browser: the device is removed from the API and the subscription dropped (so the push
 * service forgets it too). Best effort and bounded: a failed call must never stop a sign-out, and the API also ends the device
 * when the session ends.
 */
export async function disableBrowserPush(options: { strict?: boolean } = {}): Promise<void> {
  const deviceId = readStoredDeviceId();
  const registration = await existingRegistration();
  const subscription = await registration?.pushManager.getSubscription().catch(() => null);
  let failure: unknown;
  if (deviceId) {
    try {
      ensureOk(
        await getBrowserApi().DELETE("/api/v1/me/push-devices/{id}", { params: { path: { id: deviceId } } }),
      );
    } catch (error) {
      // already gone (404) is fine; anything else is reported only when the person asked for this
      if (!(error instanceof ApiRequestError && error.status === 404)) failure = error;
    }
  }
  await subscription?.unsubscribe().catch(() => undefined);
  storeDeviceId(null);
  if (failure && options.strict) throw failure;
}

/** Sign-out: stops browser pushes for this browser while the session still works; never throws, never waits long. */
export async function releaseBrowserPushAtSignOut(timeoutMs = 3000): Promise<void> {
  if (!readStoredDeviceId() && !(await hasBrowserSubscription())) return;
  await Promise.race([
    disableBrowserPush().catch(() => undefined),
    new Promise<void>((resolve) => setTimeout(resolve, timeoutMs)),
  ]);
}
