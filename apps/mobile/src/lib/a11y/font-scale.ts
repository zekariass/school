/**
 * Dynamic type (M14c). Text follows the system font size (iOS "Larger Text", Android "Font size"), but every text style stops
 * growing at a cap, so a person at the largest accessibility size still sees a layout that works: reading text may grow to
 * twice its size, headings less (they are large already), and text inside fixed-size cells (calendar days, roster tiles, chips,
 * tab labels) at most about one and a third. Pure, tested; `ui/text.tsx` and `ui/text-field.tsx` apply it as
 * `maxFontSizeMultiplier`.
 */

import type { TextVariant } from '@/lib/theme/typography';

/** Largest multiplier of each text style when the text has room to wrap. */
export const FONT_SCALE_CAP: Record<TextVariant, number> = {
  display: 1.3,
  title: 1.5,
  title2: 1.6,
  heading: 1.8,
  body: 2,
  callout: 2,
  caption: 2,
  label: 2,
  overline: 1.6,
  button: 2,
};

/** Largest multiplier for text in a fixed-size cell or a single-line chip (the cell cannot grow with it). */
export const DENSE_FONT_SCALE_CAP = 1.3;

/** The cap for a text style (`dense`: the text sits in a fixed-size cell or a single-line chip). */
export function fontScaleCap(variant: TextVariant, dense = false): number {
  return dense ? Math.min(DENSE_FONT_SCALE_CAP, FONT_SCALE_CAP[variant]) : FONT_SCALE_CAP[variant];
}

/** The multiplier a text really gets for the system's `fontScale`: smaller settings are followed, larger ones stop at the cap. */
export function effectiveFontScale(systemScale: number, cap: number): number {
  if (!Number.isFinite(systemScale) || systemScale <= 0) return 1;
  return Math.min(systemScale, cap);
}

/** Cap of a text input (it is one tall line the person types in): reading size, never more than twice. */
export const INPUT_FONT_SCALE_CAP = 2;

/**
 * From this system font scale on (iOS "Larger Text" at its last standard step and every accessibility size), side-by-side
 * layouts that would squeeze words (two buttons in a row, two columns of tiles, a time beside a name) stack instead.
 */
export const LARGE_TEXT_SCALE = 1.3;

/** Whether the person's text size asks for stacked layouts (`LARGE_TEXT_SCALE`). */
export function isLargeText(systemScale: number): boolean {
  return Number.isFinite(systemScale) && systemScale >= LARGE_TEXT_SCALE;
}
