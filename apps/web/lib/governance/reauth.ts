import { reauthHref } from "./view";

/**
 * "Sign in again": ends the session (the BFF revokes it and clears the cookies) and opens the sign-in page, which returns to
 * the account page. A fresh sign-in is what the identity check of a request needs. Nothing is kept: the half-filled request
 * is not carried over, the person files it again.
 */
export async function signInAgain(locale: string): Promise<void> {
  try {
    await fetch("/api/auth/logout", { method: "POST", credentials: "same-origin" });
  } catch {
    // Offline: still go to sign-in; the cookies expire on their own.
  }
  // A full navigation: the next page must render without the old session.
  window.location.assign(reauthHref(locale));
}
