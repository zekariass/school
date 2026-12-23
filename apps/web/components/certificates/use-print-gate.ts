"use client";

import { useEffect, useState } from "react";
import { loadCertificateFonts } from "./fonts";

/** How long a sheet waits for its pictures before "Print" is offered anyway (a picture that never settles must not block). */
export const PRINT_GATE_MS = 20_000;

/**
 * True when the sheet may be printed: the certificate faces are loaded and every picture has loaded and been decoded (or
 * failed), or the wait has run out. The wait
 * starts again whenever `ready` goes back to false (a new language, another student).
 */
export function usePrintGate(ready: boolean, enabled = true): boolean {
  const [waitedOut, setWaitedOut] = useState(false);
  const [fontsReady, setFontsReady] = useState(false);
  useEffect(() => {
    let live = true;
    void loadCertificateFonts().then(() => {
      if (live) setFontsReady(true);
    });
    return () => {
      live = false;
    };
  }, []);
  useEffect(() => {
    if (ready || !enabled) return;
    const timer = window.setTimeout(() => setWaitedOut(true), PRINT_GATE_MS);
    return () => {
      window.clearTimeout(timer);
      setWaitedOut(false);
    };
  }, [ready, enabled]);
  return enabled && ((ready && fontsReady) || waitedOut);
}
