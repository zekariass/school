import { describe, expect, it } from 'vitest';

import type { TextVariant } from '@/lib/theme/typography';

import { DENSE_FONT_SCALE_CAP, FONT_SCALE_CAP, INPUT_FONT_SCALE_CAP, effectiveFontScale, fontScaleCap, isLargeText } from './font-scale';

const VARIANTS: TextVariant[] = ['display', 'title', 'title2', 'heading', 'body', 'callout', 'caption', 'label', 'overline', 'button'];

describe('fontScaleCap', () => {
  it('has a cap for every text style, between 1 and 2', () => {
    for (const variant of VARIANTS) {
      expect(FONT_SCALE_CAP[variant]).toBeGreaterThanOrEqual(1);
      expect(FONT_SCALE_CAP[variant]).toBeLessThanOrEqual(2);
    }
  });

  it('lets reading text grow to twice its size and big headings less', () => {
    expect(fontScaleCap('body')).toBe(2);
    expect(fontScaleCap('caption')).toBe(2);
    expect(fontScaleCap('title')).toBeLessThan(fontScaleCap('body'));
    expect(fontScaleCap('display')).toBeLessThan(fontScaleCap('title'));
  });

  it('caps text in fixed-size cells lower, and never above the style\'s own cap', () => {
    for (const variant of VARIANTS) {
      expect(fontScaleCap(variant, true)).toBeLessThanOrEqual(DENSE_FONT_SCALE_CAP);
      expect(fontScaleCap(variant, true)).toBeLessThanOrEqual(fontScaleCap(variant));
    }
    expect(DENSE_FONT_SCALE_CAP).toBeGreaterThan(1);
  });
});

describe('effectiveFontScale', () => {
  it('follows the system setting up to the cap', () => {
    expect(effectiveFontScale(1, 2)).toBe(1);
    expect(effectiveFontScale(1.5, 2)).toBe(1.5);
    expect(effectiveFontScale(3.1, 2)).toBe(2);
    expect(effectiveFontScale(3.1, DENSE_FONT_SCALE_CAP)).toBe(DENSE_FONT_SCALE_CAP);
  });

  it('follows a smaller setting down (nothing is made bigger than the person asked)', () => {
    expect(effectiveFontScale(0.85, 2)).toBe(0.85);
  });

  it('ignores a nonsense system value', () => {
    expect(effectiveFontScale(0, 2)).toBe(1);
    expect(effectiveFontScale(Number.NaN, 2)).toBe(1);
    expect(effectiveFontScale(-1, 2)).toBe(1);
  });

  it('an input is capped at twice the size too', () => {
    expect(INPUT_FONT_SCALE_CAP).toBe(2);
  });
});

describe('isLargeText', () => {
  it('stacks from the last standard step on, never for the default or smaller sizes', () => {
    expect(isLargeText(1)).toBe(false);
    expect(isLargeText(0.82)).toBe(false);
    expect(isLargeText(1.235)).toBe(false);
    expect(isLargeText(1.353)).toBe(true);
    expect(isLargeText(3.12)).toBe(true);
    expect(isLargeText(Number.NaN)).toBe(false);
  });
});
