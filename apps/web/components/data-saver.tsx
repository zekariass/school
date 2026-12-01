"use client";

import { createContext, useCallback, useContext, useMemo, useSyncExternalStore } from "react";
import {
  DATA_SAVER_STORAGE_KEY,
  NO_HINTS,
  hintsAskToSave,
  linkPrefetch,
  parseStoredChoice,
  resolveDataSaver,
  scaleInterval,
  serializeChoice,
  type DataSaverHints,
} from "@/lib/data-saver";
import { useLocalStorageValue } from "@/lib/use-local-storage";

interface DataSaverValue {
  /** The preference in force: the person's own choice, else the browser's request to save data. */
  saver: boolean;
  /** False on the server and while the page hydrates (nothing is fetched on a guess), true afterwards. */
  ready: boolean;
  /** The person's own saved choice (`null` = none yet, so the browser's request decides). */
  choice: boolean | null;
  /** True when the browser asks to save data (shown next to the control so the default is explained). */
  browserAsks: boolean;
  setChoice: (on: boolean) => void;
}

/** Without a provider (a server render, a test) the preference is off and known. */
const DEFAULT_VALUE: DataSaverValue = { saver: false, ready: true, choice: null, browserAsks: false, setChoice: () => undefined };

/** Exported for tests, which provide a value directly; the app uses `DataSaverProvider`. */
export const DataSaverContext = createContext<DataSaverValue>(DEFAULT_VALUE);
export type { DataSaverValue };

// ---- the browser's hints, as an external store ------------------------------------------------------------------

type ConnectionLike = { saveData?: boolean; addEventListener?: (type: string, listener: () => void) => void; removeEventListener?: (type: string, listener: () => void) => void };

function connection(): ConnectionLike | undefined {
  return typeof navigator === "undefined" ? undefined : (navigator as Navigator & { connection?: ConnectionLike }).connection;
}

function readHints(): DataSaverHints {
  const saveData = connection()?.saveData;
  let prefersReducedData: boolean | null = null;
  try {
    if (typeof window !== "undefined" && typeof window.matchMedia === "function") {
      prefersReducedData = window.matchMedia("(prefers-reduced-data: reduce)").matches;
    }
  } catch {
    // an engine that does not know the feature: no hint
  }
  return { saveData: typeof saveData === "boolean" ? saveData : null, prefersReducedData };
}

/** The hints as one primitive, so the store's snapshot is stable between changes. */
function hintsKey(): string {
  const { saveData, prefersReducedData } = readHints();
  return `${saveData}|${prefersReducedData}`;
}

function parseHintsKey(key: string): DataSaverHints {
  const [saveData, reduced] = key.split("|");
  const toBool = (value: string | undefined) => (value === "true" ? true : value === "false" ? false : null);
  return { saveData: toBool(saveData), prefersReducedData: toBool(reduced) };
}

function subscribeHints(onChange: () => void): () => void {
  const conn = connection();
  conn?.addEventListener?.("change", onChange);
  let media: MediaQueryList | undefined;
  try {
    media = typeof window !== "undefined" && typeof window.matchMedia === "function" ? window.matchMedia("(prefers-reduced-data: reduce)") : undefined;
    media?.addEventListener?.("change", onChange);
  } catch {
    media = undefined;
  }
  return () => {
    conn?.removeEventListener?.("change", onChange);
    media?.removeEventListener?.("change", onChange);
  };
}

const noopSubscribe = () => () => undefined;

// ---- provider --------------------------------------------------------------------------------------------------

/**
 * Provides the data-saver preference to the whole app (`components/providers.tsx`). The saved choice is the plain
 * boolean under `school.dataSaver`; the browser's hints are the default.
 */
export function DataSaverProvider({ children }: { children: React.ReactNode }) {
  const [stored, store] = useLocalStorageValue(DATA_SAVER_STORAGE_KEY);
  const hints = parseHintsKey(useSyncExternalStore(subscribeHints, hintsKey, () => `${NO_HINTS.saveData}|${NO_HINTS.prefersReducedData}`));
  const ready = useSyncExternalStore(noopSubscribe, () => true, () => false);
  const setChoice = useCallback((on: boolean) => store(serializeChoice(on)), [store]);
  const value = useMemo<DataSaverValue>(
    () => ({
      saver: ready && resolveDataSaver({ stored, hints }),
      ready,
      choice: parseStoredChoice(stored),
      browserAsks: hintsAskToSave(hints),
      setChoice,
    }),
    // `hints` is rebuilt on every render from a primitive key; depend on its parts.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [ready, stored, hints.saveData, hints.prefersReducedData, setChoice],
  );
  return <DataSaverContext.Provider value={value}>{children}</DataSaverContext.Provider>;
}

export function useDataSaver(): DataSaverValue {
  return useContext(DataSaverContext);
}

/** `prefetch` for a link under the preference. */
export function useLinkPrefetch(): false | undefined {
  const { saver, ready } = useDataSaver();
  return linkPrefetch({ saver, ready });
}

/** A polling interval under the preference (doubled). Accepts what TanStack's `refetchInterval` accepts as a number. */
export function useSaverInterval<T extends number | false | undefined>(interval: T): T | number {
  const { saver } = useDataSaver();
  return scaleInterval(interval, saver);
}

/**
 * For a `refetchInterval` function (`(query) => number | false`): the same function with the result doubled under
 * the preference. Create it inside the component that reads the preference.
 */
export function useSaverIntervalFn<Q>(fn: (query: Q) => number | false | undefined): (query: Q) => number | false | undefined {
  const { saver } = useDataSaver();
  return useCallback((query: Q) => scaleInterval(fn(query), saver), [fn, saver]);
}
