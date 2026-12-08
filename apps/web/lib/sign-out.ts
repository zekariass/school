import { examDeviceKeys } from "@/lib/exams/student/device-keys";
import { liveExams } from "@/lib/exams/student/live";
import { forgetPayment } from "@/lib/payments/return-memory";

const EXAM_SEND_MS = 5000;

/** Client side of sign-out: the BFF revokes the session and clears the cookies. */
export async function signOut(locale: string): Promise<void> {
  // Answers of a running exam that still wait go out while the session lasts (the browser asks if some could not).
  await liveExams.send(EXAM_SEND_MS);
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
}
