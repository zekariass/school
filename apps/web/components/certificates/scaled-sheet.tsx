"use client";

import { useLayoutEffect, useRef, useState } from "react";
import type { PageGeometry } from "@school/certificates";
import { cn } from "@/lib/utils";

/** CSS pixels in a millimetre (96 per inch). */
const MM_TO_PX = 96 / 25.4;

/** The scale that fits a sheet of `widthMm` into `availablePx`: never above 1 (a preview is not enlarged), never zero. */
export function fitScale(widthMm: number, availablePx: number): number {
  if (!(availablePx > 0) || !(widthMm > 0)) return 1;
  return Math.max(0.05, Math.min(1, availablePx / (widthMm * MM_TO_PX)));
}

/**
 * Print rules of the preview: the printed page is the sheet itself, unscaled and at the page's corner. (The scale and the
 * frame only exist on the screen.)
 */
export const FIT_PRINT_CSS = `@media print{.cert-fit{height:auto!important;width:auto!important;overflow:visible!important}.cert-fit__inner{transform:none!important;width:auto!important}}`;

/**
 * Shows a sheet of millimetres at the size that fits the screen. The sheet is drawn at its true size and shrunk with a CSS
 * transform; the wrapper takes the scaled height so nothing overlaps. Hidden until it knows the width, so there is no jump.
 */
export function ScaledSheet({ page, children, className }: { page: PageGeometry; children: React.ReactNode; className?: string }) {
  const outer = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState<number | null>(null);

  useLayoutEffect(() => {
    const element = outer.current;
    if (!element) return;
    const measure = () => setWidth(element.clientWidth);
    measure();
    if (typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  const scale = width === null ? 1 : fitScale(page.widthMm, width);
  return (
    <div className={cn("rounded-2xl border bg-muted/40 p-2 shadow-sm sm:p-4 print:border-0 print:bg-transparent print:p-0 print:shadow-none", className)}>
      <div
        ref={outer}
        dir="ltr"
        className="cert-fit w-full overflow-hidden"
        style={{ height: page.heightMm * MM_TO_PX * scale, visibility: width === null ? "hidden" : "visible" }}
      >
        <div className="cert-fit__inner" style={{ width: `${page.widthMm}mm`, transform: `scale(${scale})`, transformOrigin: "top left" }}>
          {children}
        </div>
      </div>
    </div>
  );
}
