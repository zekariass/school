"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { qrProblemKind } from "@/lib/attendance/qr";
import {
  clockOffsetMs,
  connectivity,
  displayState,
  mergeWindows,
  serverNow,
  shouldRefresh,
  toWindows,
  type CodeWindow,
  type Connectivity,
  type DisplayState,
} from "@/lib/attendance/qr-codes";
import { fetchQrCodes } from "@/lib/attendance/qr-queries";

/** How often the display checks the clock (the countdown ring and the code change with it). */
const TICK_MS = 250;
/** How often it asks whether more codes are needed. */
const CHECK_MS = 10_000;

export type CodesStatus =
  /** Nothing fetched yet. */
  | "loading"
  /** Codes are held (a later fetch may have failed: see `failing`). */
  | "ready"
  /** The API says the session is closed or ran out (409 `attendance.qr_session_closed`). */
  | "closed"
  /** The first fetch was refused (403/404): this person may not run the session. */
  | "denied"
  /** The first fetch failed and nothing is held. */
  | "failed";

export interface RotatingCodes {
  status: CodesStatus;
  /** What to draw now. Secrets: the payload exists only here, in React state. */
  display: DisplayState;
  /** The server's idea of "now" (device clock moved by the offset the API revealed). */
  nowMs: number;
  /** The last fetch failed: the display runs on the codes it holds. */
  failing: boolean;
  connectivity: Connectivity;
  /** Ask the API again now. */
  reload: () => void;
}

/**
 * The codes of a rotating-code session, kept in memory for the display (M7e-b): the API hands out the current window and
 * about ten minutes ahead; the hook picks the one for "now" on its own clock, so the display keeps rotating when the
 * connection drops, and asks again while it can. Codes are secrets: they live in this hook's React state only (never in
 * the query cache, storage, a URL, the title or a log).
 */
export function useRotatingCodes(schoolId: string, sessionId: string): RotatingCodes {
  const [windows, setWindows] = useState<CodeWindow[]>([]);
  const [offset, setOffset] = useState(0);
  const [status, setStatus] = useState<CodesStatus>("loading");
  const [failing, setFailing] = useState(false);
  const [deviceNow, setDeviceNow] = useState(() => Date.now());
  const lastFetch = useRef(0);
  const inFlight = useRef(false);
  /** The API said the session is closed: that never changes, so nothing is asked again. */
  const over = useRef(false);
  const held = useRef<{ windows: CodeWindow[]; offset: number }>({ windows: [], offset: 0 });

  useEffect(() => {
    held.current = { windows, offset };
  }, [windows, offset]);

  const load = useCallback(async () => {
    if (inFlight.current || over.current) return;
    inFlight.current = true;
    try {
      const answer = await fetchQrCodes(schoolId, sessionId);
      const received = Date.now();
      lastFetch.current = received;
      const fresh = toWindows(answer.codes);
      const nextOffset = clockOffsetMs(answer.serverTime, received);
      setOffset(nextOffset);
      setWindows((prev) => mergeWindows(prev, fresh, serverNow(received, nextOffset)));
      setFailing(false);
      setStatus("ready");
    } catch (error) {
      const kind = qrProblemKind(error);
      if (kind === "closed") {
        over.current = true;
        setStatus("closed");
      }
      else if (kind === "denied" || kind === "notFound") setStatus((s) => (s === "ready" ? s : "denied"));
      else {
        setFailing(true);
        setStatus((s) => (s === "loading" ? "failed" : s));
      }
    } finally {
      inFlight.current = false;
    }
  }, [schoolId, sessionId]);

  // The first fetch is deferred one tick so no state is set synchronously inside the effect. When the display is left
  // (or hidden by the router, which keeps the page alive) the codes are dropped from memory and fetched again on return.
  useEffect(() => {
    const first = setTimeout(() => void load(), 0);
    return () => {
      clearTimeout(first);
      lastFetch.current = 0;
      over.current = false;
      setWindows([]);
      setStatus("loading");
    };
  }, [load]);

  useEffect(() => {
    const tick = setInterval(() => setDeviceNow(Date.now()), TICK_MS);
    const check = setInterval(() => {
      const now = Date.now();
      const { windows: w, offset: o } = held.current;
      if (shouldRefresh({ windows: w, nowMs: serverNow(now, o), lastFetchDeviceMs: lastFetch.current, deviceMs: now })) void load();
    }, CHECK_MS);
    const wake = () => {
      setDeviceNow(Date.now());
      if (document.visibilityState === "visible") void load();
    };
    window.addEventListener("online", wake);
    document.addEventListener("visibilitychange", wake);
    return () => {
      clearInterval(tick);
      clearInterval(check);
      window.removeEventListener("online", wake);
      document.removeEventListener("visibilitychange", wake);
    };
  }, [load]);

  const nowMs = serverNow(deviceNow, offset);
  const display = displayState(windows, nowMs);
  const horizon = display.kind === "showing" ? display.horizonMs : 0;
  return { status, display, nowMs, failing, connectivity: connectivity(failing, horizon), reload: () => void load() };
}
