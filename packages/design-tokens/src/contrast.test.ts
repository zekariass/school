import { describe, expect, it } from 'vitest';

import { blend, contrastRatio } from './contrast';
import { colors, palette, type SemanticColors } from './tokens';

/**
 * WCAG 2.2 AA for the design tokens, light and dark (M14b):
 *  - text (1.4.3): 4.5:1, or 3:1 for large text (>= 24 px, or >= 18.66 px bold);
 *  - non-text (1.4.11): 3:1 for the boundary of a form field, the focus ring and the fill of a control.
 * Every pair here is a pair the web or the phone really paints (see the notes on each group).
 */

const AA_TEXT = 4.5;
const AA_UI = 3;

type Token = keyof SemanticColors;

/** Text colour on its background, in the shadcn pairing every screen uses. */
const TEXT_ON: [Token, Token][] = [
  ['foreground', 'background'],
  ['cardForeground', 'card'],
  ['popoverForeground', 'popover'],
  ['mutedForeground', 'background'],
  ['mutedForeground', 'card'],
  ['mutedForeground', 'muted'],
  ['primaryForeground', 'primary'],
  ['secondaryForeground', 'secondary'],
  ['accentForeground', 'accent'],
  ['destructiveForeground', 'destructive'],
  // Coloured text straight on the page and on cards (links, `text-destructive` errors, status text).
  ['primary', 'background'],
  ['primary', 'card'],
  ['destructive', 'background'],
  ['destructive', 'card'],
  ['success', 'background'],
  ['success', 'card'],
  ['warning', 'background'],
  ['warning', 'card'],
  ['info', 'background'],
  ['info', 'card'],
];

/**
 * Tinted surfaces the screens use (`bg-<token>/<n>`). Body text on them is `foreground` or `muted-foreground`;
 * `coloredText` says whether the token's own colour is also used as text on its tint (warning is only ever an
 * icon colour there, so it needs 3:1 as a graphic, not 4.5:1).
 */
const TINTS: { token: Token; alphas: number[]; coloredText: boolean }[] = [
  { token: 'primary', alphas: [0.05, 0.1], coloredText: true },
  { token: 'destructive', alphas: [0.1], coloredText: true },
  { token: 'success', alphas: [0.1], coloredText: true },
  { token: 'info', alphas: [0.1], coloredText: true },
  { token: 'warning', alphas: [0.1, 0.15, 0.2], coloredText: false },
];

/** Boundaries and fills that identify a control (1.4.11). */
const UI_ON: [Token, Token][] = [
  ['input', 'background'], // a text field's border on the page
  ['input', 'card'], // ... and inside a card
  ['ring', 'background'], // the focus ring
  ['ring', 'card'],
  ['primary', 'background'], // a primary button, a selected tab or toggle
  ['primary', 'card'],
  ['destructive', 'background'],
  ['destructive', 'card'],
];

describe.each(['light', 'dark'] as const)('%s theme', (mode) => {
  const c = colors[mode];

  it.each(TEXT_ON)('%s text on %s is at least 4.5:1', (fg, bg) => {
    expect(contrastRatio(c[fg], c[bg]), `${fg} on ${bg}`).toBeGreaterThanOrEqual(AA_TEXT);
  });

  for (const { token, alphas, coloredText } of TINTS) {
    it.each(alphas)(`${token} and body text on ${token}/%s meet AA`, (alpha) => {
      const surface = blend(c[token], c.background, alpha);
      expect(contrastRatio(c[token], surface), `${token} on tint`).toBeGreaterThanOrEqual(coloredText ? AA_TEXT : AA_UI);
      expect(contrastRatio(c.foreground, surface), 'foreground on tint').toBeGreaterThanOrEqual(AA_TEXT);
      expect(contrastRatio(c.mutedForeground, surface), 'muted on tint').toBeGreaterThanOrEqual(AA_TEXT);
    });
  }

  it.each(UI_ON)('%s against %s is at least 3:1 (non-text)', (fg, bg) => {
    expect(contrastRatio(c[fg], c[bg]), `${fg} on ${bg}`).toBeGreaterThanOrEqual(AA_UI);
  });

  it('the points bubbles keep dark text readable', () => {
    // `bg-points-positive` and `bg-points-needs-work` carry `text-slate-950` numbers.
    expect(contrastRatio(palette.slate[950], c.pointsPositive)).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(palette.slate[950], c.pointsNeedsWork)).toBeGreaterThanOrEqual(AA_TEXT);
  });

  it('keyboard focus is visible on every surface it appears on', () => {
    for (const surface of ['background', 'card', 'muted'] as const) {
      expect(contrastRatio(c.ring, c[surface]), `ring on ${surface}`).toBeGreaterThanOrEqual(AA_UI);
    }
  });
});

describe('contrast math', () => {
  it('matches the WCAG reference values', () => {
    expect(contrastRatio('#000000', '#FFFFFF')).toBeCloseTo(21, 5);
    expect(contrastRatio('#FFFFFF', '#FFFFFF')).toBeCloseTo(1, 5);
    // #767676 on white is the well-known 4.54:1.
    expect(contrastRatio('#767676', '#FFFFFF')).toBeCloseTo(4.54, 2);
  });

  it('blends a colour over an opaque background', () => {
    expect(blend('#000000', '#FFFFFF', 0.5)).toBe('#808080');
    expect(blend('#123456', '#FFFFFF', 1)).toBe('#123456');
  });
});
