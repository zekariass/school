/**
 * Screenshot and screen-recording protection for the add-account sheet. The sheet is a React Native `Modal`, which on Android is a
 * **separate dialog window that copies the activity's FLAG_SECURE only when it is created**. A guard that turns protection on after
 * the sheet has mounted (`usePreventScreenCapture` inside it) protects the activity window but not the dialog the number is typed
 * in. So protection is acquired **before** the sheet is mounted (`acquire` resolves first, then the sheet opens) and released when
 * it is closed and when its owner goes away. If protection cannot be turned on, the sheet is **not opened** (fail closed).
 */
export interface CaptureApi {
  prevent: (key: string) => Promise<void>;
  allow: (key: string) => Promise<void>;
}

export function createCaptureLock(api: CaptureApi, key: string) {
  let held = false;
  let disposed = false;
  const release = async (): Promise<void> => {
    if (!held) return;
    held = false;
    try {
      await api.allow(key);
    } catch {
      // Nothing more can be done: the flag is cleared with the window.
    }
  };
  return {
    /** Turns protection on; true when it is on and the sheet may open. A lock that was disposed meanwhile gives it back at once. */
    async acquire(): Promise<boolean> {
      if (held) return true;
      try {
        await api.prevent(key);
      } catch {
        return false;
      }
      if (disposed) {
        await api.allow(key).catch(() => undefined);
        return false;
      }
      held = true;
      return true;
    },
    release,
    /** The owner goes away: protection is given back (and one that is still being acquired is given back when it lands). */
    dispose(): Promise<void> {
      disposed = true;
      return release();
    },
    /** The owner mounted (again: React may run an effect twice in development). */
    revive(): void {
      disposed = false;
    },
    isHeld: () => held,
  };
}

export const ACCOUNT_CAPTURE_KEY = 'payout-account';
