"use client";

import { useEffect, useRef, useState } from "react";

/** Below this width (Tailwind's `lg`) the filters fold away after a search, so the person's place on the page is lost. */
const WIDE = "(min-width: 1024px)";

/**
 * What a person who searched needs when the results arrive: on a phone (where the filter form folds) focus moves to the
 * results heading, and a polite status line says what is shown. `ask` is called by each search a person asks for (the
 * button, a chip, "Clear"); `busy` is whether the results are being fetched (not "load more"); `settled` is true once the
 * answer of the last asked search is on screen. Focus also moves, at any width, after a chip is removed (the chip is gone
 * and so is the focus). The heading carries `tabIndex={-1}` and no outline: it is a landing point, not a control.
 */
export function useResultsAnnouncement(busy: boolean) {
  const headingRef = useRef<HTMLHeadingElement>(null);
  const [asked, setAsked] = useState(0);
  const handled = useRef(0);
  const focusWanted = useRef(false);
  const settled = asked > 0 && !busy;

  useEffect(() => {
    if (!settled || handled.current === asked) return;
    handled.current = asked;
    const narrow = typeof window !== "undefined" && typeof window.matchMedia === "function" ? !window.matchMedia(WIDE).matches : false;
    if (focusWanted.current || narrow) headingRef.current?.focus();
  }, [settled, asked]);

  return {
    headingRef,
    settled,
    /** `focus: true` moves focus to the heading at any width. */
    ask: (options?: { focus?: boolean }) => {
      focusWanted.current = options?.focus === true;
      setAsked((n) => n + 1);
    },
  };
}
