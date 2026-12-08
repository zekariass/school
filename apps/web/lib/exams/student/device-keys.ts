import { createDeviceKeys } from "./device-key";

/** The one place of the exam screens that touches browser storage: this tab's `sessionStorage`, for the device key only. */
let keys: ReturnType<typeof createDeviceKeys> | undefined;

export function examDeviceKeys() {
  if (!keys) {
    const made = createDeviceKeys(
      () => window.sessionStorage,
      (count) => window.crypto.getRandomValues(new Uint8Array(count)),
    );
    window.addEventListener("pagehide", () => made.leave());
    window.addEventListener("pageshow", () => made.back());
    keys = made;
  }
  return keys;
}
