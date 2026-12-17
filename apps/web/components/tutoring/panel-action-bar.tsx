"use client";

import { useEffect, useState } from "react";
import { Button } from "@/components/ui/button";

/** The id a page gives the panel (booking, request, weekly times) that the bar leads to. */
export const ACTION_PANEL_ID = "action-panel";

/** The extra space at the foot of a page that shows the bar, so nothing is covered (the bar is about 5 rem plus the safe area). */
export const ACTION_BAR_PAGE_PADDING = "pb-[calc(6rem+env(safe-area-inset-bottom))] lg:pb-0";

/** Smooth only for somebody who has not asked for less motion. */
export function scrollBehaviorFor(reducedMotion: boolean): ScrollBehavior {
  return reducedMotion ? "auto" : "smooth";
}

/** Scrolls the panel into view and puts focus on it (no address change, no hash). */
export function goToPanel(id: string): void {
  const panel = document.getElementById(id);
  if (!panel) return;
  const reduced = typeof window.matchMedia === "function" && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  panel.scrollIntoView({ behavior: scrollBehaviorFor(reduced), block: "start" });
  panel.focus({ preventScroll: true });
}

/**
 * The bar at the foot of a phone screen on a page whose panel (the booking panel, the request panel, the weekly times)
 * sits far below its sections: what it costs, when the API said so, and one button that leads to the panel. Below `lg`
 * only (`lg:hidden`), never printed, padded by the device's safe area. It steps aside while the panel itself is on screen,
 * so it never covers the panel's own buttons. The panel must have `id={panelId}` and `tabIndex={-1}`.
 */
export function PanelActionBar({ panelId = ACTION_PANEL_ID, label, detail }: { panelId?: string; label: string; detail?: string | null | undefined }) {
  const [panelInView, setPanelInView] = useState(false);

  useEffect(() => {
    const panel = document.getElementById(panelId);
    if (!panel || typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver(([entry]) => setPanelInView(entry?.isIntersecting === true));
    observer.observe(panel);
    return () => observer.disconnect();
  }, [panelId]);

  if (panelInView) return null;
  return (
    <div
      className="fixed inset-x-0 bottom-0 z-30 flex items-center gap-3 border-t bg-background/95 px-4 pt-3 pb-[max(0.75rem,env(safe-area-inset-bottom))] backdrop-blur lg:hidden print:hidden"
      data-testid="panel-action-bar"
    >
      {detail ? <p className="min-w-0 flex-1 text-sm font-semibold break-words">{detail}</p> : null}
      <Button type="button" className={detail ? "min-h-12 shrink-0" : "min-h-12 w-full"} onClick={() => goToPanel(panelId)}>
        {label}
      </Button>
    </div>
  );
}
