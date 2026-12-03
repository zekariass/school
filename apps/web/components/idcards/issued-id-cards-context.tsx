"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { usePathname } from "@/i18n/navigation";
import { isIdCardsPrintPath, type CardSheet } from "@/lib/idcards/cards";

interface IssuedIdCards {
  /** The ID cards just issued, with their QR tokens, or null. In memory only. */
  sheet: CardSheet | null;
  put: (sheet: CardSheet) => void;
  clear: () => void;
}

const Context = createContext<IssuedIdCards | null>(null);

/**
 * Holds the cards that were just issued, with their QR tokens, for the print page (M35 web).
 *
 * The tokens are shown once by the API, so they live only in this component's React state: never in a URL,
 * localStorage/sessionStorage, the TanStack Query cache or a cookie. The provider sits in the school workspace layout, so a
 * client-side navigation to the print page keeps the sheet. It is dropped as soon as the person is on any other page, when
 * the tab is hidden for good (`pagehide`), and by a reload.
 */
export function IssuedIdCardsProvider({ children, initial = null }: { children: React.ReactNode; /** A sheet to start with (tests only). */ initial?: CardSheet | null }) {
  const [sheet, setSheet] = useState<CardSheet | null>(initial);
  const pathname = usePathname();
  const [seenPath, setSeenPath] = useState(pathname);
  // Adjusting state while rendering (not in an effect): leaving the print page for any other page drops the sheet.
  if (seenPath !== pathname) {
    setSeenPath(pathname);
    if (!isIdCardsPrintPath(pathname)) setSheet(null);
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

export function useIssuedIdCards(): IssuedIdCards {
  const value = useContext(Context);
  if (!value) throw new Error("useIssuedIdCards needs an IssuedIdCardsProvider");
  return value;
}
