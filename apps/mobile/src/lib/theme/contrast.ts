/**
 * Readable text on a colour you do not choose (a class colour a school picked): the one of two inks with the higher WCAG
 * contrast ratio. Same rule as the web's `readableOn`, so a class looks the same on both.
 */

function channel(value: number): number {
  const v = value / 255;
  return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
}

/** Relative luminance (0 black .. 1 white) of `#RRGGBB`; 0.5 for anything else. */
export function relativeLuminance(hex: string): number {
  const match = /^#?([0-9a-fA-F]{6})$/.exec(hex.trim());
  if (!match) return 0.5;
  const n = parseInt(match[1]!, 16);
  return 0.2126 * channel((n >> 16) & 255) + 0.7152 * channel((n >> 8) & 255) + 0.0722 * channel(n & 255);
}

export function contrastRatio(a: string, b: string): number {
  const [hi, lo] = [relativeLuminance(a), relativeLuminance(b)].sort((x, y) => y - x) as [number, number];
  return (hi + 0.05) / (lo + 0.05);
}

/** `dark` or `light`, whichever reads better on `background`. */
export function readableOn(background: string, dark = '#0F172A', light = '#FFFFFF'): string {
  return contrastRatio(background, dark) >= contrastRatio(background, light) ? dark : light;
}
