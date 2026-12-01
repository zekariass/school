"use client";

import { useMemo } from "react";
import { qrMatrix, qrPath } from "@/lib/school/qr";
import { cn } from "@/lib/utils";

/**
 * A QR code drawn locally as SVG (black on white, with the quiet zone). Nothing is sent anywhere.
 * `size` is a number of pixels, or `"fluid"` to fill the width of the parent (a display or a printed card sets the size
 * with CSS); the picture stays square either way.
 */
export function QrCode({ value, size = 128, label, className }: { value: string; size?: number | "fluid"; label: string; className?: string }) {
  const { path, modules } = useMemo(() => {
    const matrix = qrMatrix(value);
    return { path: qrPath(matrix), modules: matrix.size };
  }, [value]);
  const quiet = 3;
  const total = modules + quiet * 2;
  const fluid = size === "fluid";
  return (
    <svg
      role="img"
      aria-label={label}
      {...(fluid ? {} : { width: size, height: size })}
      viewBox={`0 0 ${total} ${total}`}
      shapeRendering="crispEdges"
      className={cn("bg-white", fluid && "block aspect-square h-auto w-full", className)}
    >
      <path d={path} transform={`translate(${quiet} ${quiet})`} fill="#000" />
    </svg>
  );
}
