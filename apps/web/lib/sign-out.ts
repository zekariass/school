import { examDeviceKeys } from "@/lib/exams/student/device-keys";
import { liveExams } from "@/lib/exams/student/live";
import { forgetPayment } from "@/lib/payments/return-memory";
import { releaseBrowserPushAtSignOut } from "@/lib/web-push/client";

const EXAM_SEND_MS = 5000;

/**
 * Client side of sign-out: the BFF revokes the session and clears the cookies. Answers of a running exam that still wait are
 * sent first, while the session lasts; if some cannot be, `confirmUnsent` asks the person before anything is revoked. `false`
 * when they chose to stay.
 */
export async function signOut(locale: string, confirmUnsent: () => Promise<boolean>): Promise<boolean> {
  await liveExams.send(EXAM_SEND_MS);
  if (liveExams.unsaved() && !(await confirmUnsent())) return false;
  liveExams.abandonAll();
  // Stop browser notifications to this browser while the session still works (removes the device, drops the subscription).
  await releaseBrowserPushAtSignOut();
  try {
    await fetch("/api/auth/logout", { method: "POST", credentials: "same-origin" });
  } catch {
    // Offline: still leave the page; the cookies expire on their own.
  }
  // The ids of a payment this tab started (lib/payments/return-memory.ts) must not outlive the session.
  forgetPayment();
  // Nor an exam's device key.
  examDeviceKeys().forgetAll();
  // A full navigation (not the client router): the next page must render without the old session.
  const destination = `/${locale}/sign-in`;
  // eslint-disable-next-line @next/next/no-location-assign-relative-destination
  window.location.assign(destination);
  return true;
}
