/**
 * WCAG 2.x contrast math, shared by the token tests (and anything that wants to check a colour pair).
 * Pure: no imports, hex colours only (`#RRGGBB`).
 */

/** Relative luminance of a `#RRGGBB` colour (WCAG 2.x). */
export function luminance(hex: string): number {
  const [r, g, b] = [1, 3, 5].map((i) => {
    const c = parseInt(hex.slice(i, i + 2), 16) / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  }) as [number, number, number];
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

/** Contrast ratio of two `#RRGGBB` colours, 1 to 21, symmetric. */
export function contrastRatio(a: string, b: string): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x) as [number, number];
  return (hi + 0.05) / (lo + 0.05);
}

/** Colour of `fg` painted at `alpha` (0..1) over the opaque colour `bg`, as `#RRGGBB`. */
export function blend(fg: string, bg: string, alpha: number): string {
  const channel = (hex: string, i: number) => parseInt(hex.slice(i, i + 2), 16);
  const out = [1, 3, 5].map((i) => Math.round(channel(fg, i) * alpha + channel(bg, i) * (1 - alpha)));
  return `#${out.map((c) => c.toString(16).padStart(2, '0')).join('').toUpperCase()}`;
}
