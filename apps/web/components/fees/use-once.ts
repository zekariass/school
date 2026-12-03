"use client";

import { useCallback, useRef } from "react";

/**
 * A guard against a second click that lands before the button is redrawn as busy: `run` starts the action only when none
 * is under way, and `release` (on success or failure) lets the next one through. The API protects itself anyway (an
 * `Idempotency-Key` on the creates, the record's state on the decisions); this keeps the second request from being sent.
 */
export function useOnce() {
  const busy = useRef(false);
  const run = useCallback((action: () => void) => {
    if (busy.current) return;
    busy.current = true;
    action();
  }, []);
  const release = useCallback(() => {
    busy.current = false;
  }, []);
  return { run, release };
}
