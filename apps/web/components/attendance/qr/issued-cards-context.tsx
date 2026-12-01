"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { usePathname } from "@/i18n/navigation";
import { isCardsPrintPath, type CardSheet } from "@/lib/attendance/cards";

interface IssuedCards {
  /** The sheet of cards just issued, or null. In memory only. */
  sheet: CardSheet | null;
  put: (sheet: CardSheet) => void;
  clear: () => void;
}

const Context = createContext<IssuedCards | null>(null);

/**
 * Holds the QR payloads of the attendance cards that were just issued, for the print page (M7e-b).
 *
 * They are shown once by the API, so they live only in this component's React state: never in a URL,
 * localStorage/sessionStorage, the TanStack Query cache or a cookie. The provider sits in the school workspace layout,
 * so a client-side navigation to the print page keeps the sheet. It is dropped as soon as the person is on any other
 * page (a sheet is kept only while it is on screen), when the tab is hidden for good (`pagehide`), and by a reload.
 */
export function IssuedCardsProvider({ children, initial = null }: { children: React.ReactNode; /** A sheet to start with (tests only). */ initial?: CardSheet | null }) {
  const [sheet, setSheet] = useState<CardSheet | null>(initial);
  const pathname = usePathname();
  const [seenPath, setSeenPath] = useState(pathname);
  // Adjusting state while rendering (not in an effect): leaving the print page for any other page drops the sheet.
  if (seenPath !== pathname) {
    setSeenPath(pathname);
    if (!isCardsPrintPath(pathname)) setSheet(null);
  }
  const put = useCallback((next: CardSheet) => setSheet(next), []);
  const clear = useCallback(() => setSheet(null), []);

  useEffect(() => {
    const drop = () => setSheet(null);
    window.addEventListener("pagehide", drop);
    return () => window.removeEventListener("pagehide", drop);
  }, []);

  const value = useMemo(() => ({ sheet, put, clear }), [sheet, put, clear]);
  return <Context.Provider value={value}>{children}</Context.Provider>;
}

export function useIssuedCards(): IssuedCards {
  const value = useContext(Context);
  if (!value) throw new Error("useIssuedCards needs an IssuedCardsProvider");
  return value;
}
