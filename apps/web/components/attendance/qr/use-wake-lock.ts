"use client";

import { useEffect, useState } from "react";

interface WakeLockSentinelLike {
  release: () => Promise<void>;
  addEventListener: (type: "release", listener: () => void) => void;
}

interface WakeLockNavigator {
  wakeLock?: { request: (type: "screen") => Promise<WakeLockSentinelLike> };
}

/**
 * Keeps the screen awake while a code is on display, where the browser allows it (Screen Wake Lock). The browser drops
 * the lock when the tab is hidden, so it is asked for again when the tab comes back. Returns whether a lock is held.
 */
export function useWakeLock(active: boolean): boolean {
  const [held, setHeld] = useState(false);

  useEffect(() => {
    const api = (navigator as unknown as WakeLockNavigator).wakeLock;
    if (!active || !api) return;
    let sentinel: WakeLockSentinelLike | null = null;
    let cancelled = false;

    async function acquire() {
      try {
        const next = await api!.request("screen");
        if (cancelled) {
          void next.release();
          return;
        }
        sentinel = next;
        setHeld(true);
        next.addEventListener("release", () => {
          if (sentinel === next) {
            sentinel = null;
            setHeld(false);
          }
        });
      } catch {
        setHeld(false); // refused (battery saver, permissions policy): the display still works
      }
    }

    const onVisible = () => {
      if (document.visibilityState === "visible" && !sentinel) void acquire();
    };
    void acquire();
    document.addEventListener("visibilitychange", onVisible);
    return () => {
      cancelled = true;
      document.removeEventListener("visibilitychange", onVisible);
      const current = sentinel;
      sentinel = null;
      if (current) void current.release().catch(() => undefined);
      setHeld(false);
    };
  }, [active]);

  return held;
}
