import { describe, expect, it } from 'vitest';

import { colors } from '@school/design-tokens';

import { contrastRatio, readableOn, relativeLuminance } from './contrast';

describe('readableOn', () => {
  it('picks white on dark colours and dark on light colours', () => {
    expect(readableOn('#1E3A8A')).toBe('#FFFFFF');
    expect(readableOn('#FDE68A')).toBe('#0F172A');
  });

  it('picks dark ink on the green and orange the class colours and point bubbles use (white would be about 2.5:1)', () => {
    for (const bg of ['#16A34A', '#22C55E', '#F59E0B', colors.light.pointsPositive, colors.light.pointsNeedsWork]) {
      const ink = readableOn(bg);
      expect(contrastRatio(bg, ink), bg).toBeGreaterThanOrEqual(contrastRatio(bg, '#FFFFFF'));
    }
    expect(readableOn(colors.light.pointsPositive)).toBe('#0F172A');
  });

  it('always chooses the higher contrast for any colour (property check over a colour grid)', () => {
    for (let r = 0; r < 256; r += 51)
      for (let g = 0; g < 256; g += 51)
        for (let b = 0; b < 256; b += 51) {
          const hex = `#${[r, g, b].map((v) => v.toString(16).padStart(2, '0')).join('')}`;
          const ink = readableOn(hex);
          const other = ink === '#FFFFFF' ? '#0F172A' : '#FFFFFF';
          expect(contrastRatio(hex, ink)).toBeGreaterThanOrEqual(contrastRatio(hex, other));
        }
  });

  it('treats a malformed colour as mid grey instead of throwing', () => {
    expect(relativeLuminance('nope')).toBe(0.5);
    expect(typeof readableOn('nope')).toBe('string');
  });
});
