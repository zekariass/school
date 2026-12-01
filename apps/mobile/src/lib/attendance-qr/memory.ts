/**
 * Whatever the QR check-in keeps in memory (the display's codes, the scanner's recent scans) registers a wiper here, so that
 * sign-out and the end of a session drop it at once, whichever screen is open. Nothing here is ever on disk.
 */

const wipers = new Set<() => void>();

/** Registers `wipe`; returns the function that unregisters it (a screen's cleanup). */
export function registerAttendanceQrWiper(wipe: () => void): () => void {
  wipers.add(wipe);
  return () => {
    wipers.delete(wipe);
  };
}

/** Called at sign-out and when the session ends, next to `clearMessagingMemory`. */
export function clearAttendanceQrMemory(): void {
  for (const wipe of [...wipers]) {
    try {
      wipe();
    } catch {
      // A wiper that fails must not stop the others.
    }
  }
}
