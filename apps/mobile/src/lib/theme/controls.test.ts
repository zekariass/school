import { describe, expect, it } from 'vitest';

import { borderWidths, colors, controlHeights, minTouchTarget, radiusRoles } from '@school/design-tokens';

import { AA_LARGE_OR_UI, AA_TEXT, contrastRatio } from '@/lib/a11y/contrast';

import { avatarRadius, buttonLook, buttonPaddingX, buttonSideSlop, fieldLook, hitSlopFor, noticeLook, tagLook, SCRIM_OPACITY, type ButtonVariant, type NoticeTone, type TagTone } from './controls';

const modes = ['light', 'dark'] as const;

describe.each(modes)('shared controls, %s', (mode) => {
  const c = colors[mode];

  it.each(['primary', 'secondary', 'ghost', 'destructive'] as ButtonVariant[])('the %s button label reads at 4.5:1 at rest and pressed', (variant) => {
    const look = buttonLook(variant, c, borderWidths.control);
    // A ghost button sits on the page or on a card; its fill is transparent.
    const rest = look.background === 'transparent' ? [c.background, c.card] : [look.background];
    for (const bg of rest) expect(contrastRatio(look.foreground, bg), `${variant} rest on ${bg}`).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(look.foreground, look.pressed), `${variant} pressed`).toBeGreaterThanOrEqual(AA_TEXT);
  });

  it('the secondary button border and the destructive one are visible against the page (3:1 for the strong border is not required, it is decorative; the red one is)', () => {
    expect(contrastRatio(buttonLook('destructive', c, 1.5).border, c.background)).toBeGreaterThanOrEqual(AA_LARGE_OR_UI);
    expect(buttonLook('secondary', c, 1.5).borderWidth).toBe(1.5);
  });

  it('a field is raised with a 1.5 px control border at rest, and 2 px at focus and on error, each at least 3:1 on the page', () => {
    const rest = fieldLook('rest', c, borderWidths);
    expect(rest).toMatchObject({ backgroundColor: c.raised, borderWidth: 1.5 });
    expect(fieldLook('focus', c, borderWidths).borderWidth).toBe(2);
    expect(fieldLook('error', c, borderWidths).borderWidth).toBe(2);
    for (const state of ['rest', 'focus', 'error'] as const) {
      expect(contrastRatio(fieldLook(state, c, borderWidths).borderColor, c.background), state).toBeGreaterThanOrEqual(AA_LARGE_OR_UI);
    }
    expect(fieldLook('error', c, borderWidths).borderColor).toBe(c.destructive);
  });

  it.each(['neutral', 'info', 'success', 'warning', 'danger'] as NoticeTone[])('the %s notice title and icon read at 4.5:1 on its soft fill, the bar at 3:1 on the page', (tone) => {
    const look = noticeLook(tone, c);
    expect(contrastRatio(look.ink, look.background)).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(c.foreground, look.background)).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(look.bar, c.background)).toBeGreaterThanOrEqual(AA_LARGE_OR_UI);
  });

  it.each(['neutral', 'primary', 'success', 'warning', 'danger', 'info'] as TagTone[])('the %s tag reads at 4.5:1, its dot at 3:1', (tone) => {
    const look = tagLook(tone, c);
    expect(contrastRatio(look.ink, look.background)).toBeGreaterThanOrEqual(AA_TEXT);
    if (look.dot) expect(contrastRatio(look.dot, look.background)).toBeGreaterThanOrEqual(AA_LARGE_OR_UI);
  });

  it('only the four status tags carry a dot', () => {
    expect((['success', 'warning', 'danger', 'info'] as TagTone[]).every((tone) => tagLook(tone, c).dot !== null)).toBe(true);
    expect((['neutral', 'primary'] as TagTone[]).every((tone) => tagLook(tone, c).dot === null)).toBe(true);
  });

  it('a selected chip (brand text on the soft brand fill) and a selected segment (white on primary) read at 4.5:1; the chip border is 3:1', () => {
    expect(contrastRatio(c.brand, c.primarySoft)).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(c.primaryForeground, c.primary)).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(c.primary, c.primarySoft)).toBeGreaterThanOrEqual(AA_LARGE_OR_UI);
    expect(contrastRatio(c.foreground, c.raised)).toBeGreaterThanOrEqual(AA_TEXT);
  });
});

describe('sizes and shapes', () => {
  it('buttons are 56, 48 and 40 tall, controls radius 6, and a Dense button keeps a 44 pt target through its hit slop', () => {
    expect(controlHeights).toEqual({ primary: 56, default: 48, dense: 40 });
    expect(radiusRoles.control).toBe(6);
    expect(controlHeights.dense + 2 * hitSlopFor(controlHeights.dense, minTouchTarget)).toBeGreaterThanOrEqual(minTouchTarget);
    expect(hitSlopFor(56, minTouchTarget)).toBe(4);
  });

  it('avatars are rounded squares: 8, and 12 from 56 pt', () => {
    expect([24, 40, 55].map(avatarRadius)).toEqual([8, 8, 8]);
    expect([56, 96, 160].map(avatarRadius)).toEqual([12, 12, 12]);
  });

  it('the scrim is 60 percent', () => {
    expect(SCRIM_OPACITY).toBe(0.6);
  });
});

describe('button padding', () => {
  it('a hugging text-only button has no side padding but keeps touch area, the others keep 20', () => {
    expect(buttonPaddingX('ghost', false)).toBe(0);
    expect(buttonSideSlop('ghost', false)).toBeGreaterThanOrEqual(12);
    for (const v of ['primary', 'secondary', 'destructive'] as const) {
      expect(buttonPaddingX(v, false)).toBe(20);
      expect(buttonPaddingX(v, true)).toBe(20);
    }
    expect(buttonPaddingX('ghost', true)).toBe(20);
  });
});
