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
  ['primaryForeground', 'primaryPressed'],
  ['secondaryForeground', 'secondary'],
  ['accentForeground', 'accent'],
  ['destructiveForeground', 'destructive'],
  ['highlightForeground', 'highlight'],
  // Coloured text straight on the page and on cards (links, `text-destructive` errors, status text).
  // The brand colour as text is `brand`; `primary` is the fill of a button and is not used as text (it is 3.8:1 on the dark page).
  ['brand', 'background'],
  ['brand', 'card'],
  ['destructive', 'background'],
  ['destructive', 'card'],
  ['success', 'background'],
  ['success', 'card'],
  ['warning', 'background'],
  ['warning', 'card'],
  ['info', 'background'],
  ['info', 'card'],
];

/** The surfaces of the new look: every text level passes on all of them (the third level is the lowest, 4.5:1 on a raised surface). */
const SURFACES: Token[] = ['background', 'card', 'raised'];
const SOFT_TONES: [text: Token, soft: Token][] = [
  ['brand', 'primarySoft'],
  ['brand', 'accent'],
  ['success', 'successSoft'],
  ['warning', 'warningSoft'],
  ['destructive', 'dangerSoft'],
  ['info', 'infoSoft'],
];

/**
 * Tinted surfaces the screens use (`bg-<token>/<n>`). Body text on them is `foreground` or `muted-foreground`;
 * `text` is the colour of the token's own text on its tint (warning is only ever an icon colour there, so it needs
 * 3:1 as a graphic, not 4.5:1).
 */
const TINTS: { token: Token; text: Token; alphas: number[]; coloredText: boolean }[] = [
  { token: 'primary', text: 'brand', alphas: [0.05, 0.1], coloredText: true },
  { token: 'destructive', text: 'destructive', alphas: [0.1], coloredText: true },
  { token: 'success', text: 'success', alphas: [0.1], coloredText: true },
  { token: 'info', text: 'info', alphas: [0.1], coloredText: true },
  { token: 'warning', text: 'warning', alphas: [0.1, 0.15, 0.2], coloredText: false },
];

/** Boundaries and fills that identify a control (1.4.11). */
const UI_ON: [Token, Token][] = [
  ['input', 'background'], // a text field's border on the page
  ['input', 'card'], // ... and inside a card
  ['input', 'raised'], // ... and on a raised surface
  ['ring', 'background'], // the focus ring
  ['ring', 'card'],
  ['ring', 'raised'],
  ['primary', 'background'], // a primary button, a selected tab or toggle
  ['primary', 'card'],
  ['primary', 'raised'],
  ['destructive', 'background'],
  ['destructive', 'card'],
  // Solid status fills (dots, progress, icons).
  ['successFill', 'background'],
  ['successFill', 'card'],
  ['warningFill', 'background'],
  ['warningFill', 'card'],
  ['dangerFill', 'background'],
  ['dangerFill', 'card'],
  ['infoFill', 'background'],
  ['infoFill', 'card'],
  ['neutralFill', 'background'],
  ['neutralFill', 'card'],
];

describe.each(['light', 'dark'] as const)('%s theme', (mode) => {
  const c = colors[mode];

  it.each(TEXT_ON)('%s text on %s is at least 4.5:1', (fg, bg) => {
    expect(contrastRatio(c[fg], c[bg]), `${fg} on ${bg}`).toBeGreaterThanOrEqual(AA_TEXT);
  });

  it.each(SURFACES)('all three text levels are readable on %s', (surface) => {
    for (const level of ['foreground', 'mutedForeground', 'tertiaryForeground', 'brand'] as const) {
      expect(contrastRatio(c[level], c[surface]), `${level} on ${surface}`).toBeGreaterThanOrEqual(AA_TEXT);
    }
  });

  it.each(SOFT_TONES)('%s text on the soft background %s is at least 4.5:1', (text, soft) => {
    expect(contrastRatio(c[text], c[soft]), `${text} on ${soft}`).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(c.foreground, c[soft]), `foreground on ${soft}`).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(c.mutedForeground, c[soft]), `muted on ${soft}`).toBeGreaterThanOrEqual(AA_TEXT);
  });

  it('text on a pressed or hovered row stays readable (the third level too)', () => {
    expect(contrastRatio(c.foreground, c.pressed)).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(c.mutedForeground, c.pressed)).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(c.brand, c.pressed)).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(c.tertiaryForeground, c.pressed)).toBeGreaterThanOrEqual(AA_TEXT);
  });

  for (const { token, text, alphas, coloredText } of TINTS) {
    it.each(alphas)(`${text} and body text on ${token}/%s meet AA`, (alpha) => {
      const surface = blend(c[token], c.background, alpha);
      expect(contrastRatio(c[text], surface), `${text} on tint`).toBeGreaterThanOrEqual(coloredText ? AA_TEXT : AA_UI);
      expect(contrastRatio(c.foreground, surface), 'foreground on tint').toBeGreaterThanOrEqual(AA_TEXT);
      expect(contrastRatio(c.mutedForeground, surface), 'muted on tint').toBeGreaterThanOrEqual(AA_TEXT);
    });
  }

  it.each(UI_ON)('%s against %s is at least 3:1 (non-text)', (fg, bg) => {
    expect(contrastRatio(c[fg], c[bg]), `${fg} on ${bg}`).toBeGreaterThanOrEqual(AA_UI);
  });

  it('the primary fill is distinguishable from its soft tint (selected against unselected)', () => {
    expect(contrastRatio(c.primary, c.primarySoft)).toBeGreaterThanOrEqual(AA_UI);
  });

  it('hairlines and strong dividers are decorative: they stay quieter than a control border', () => {
    expect(contrastRatio(c.border, c.background)).toBeLessThan(contrastRatio(c.input, c.background));
    expect(contrastRatio(c.borderStrong, c.background)).toBeLessThan(contrastRatio(c.input, c.background));
  });

  it('the points bubbles keep dark text readable', () => {
    // `bg-points-positive` and `bg-points-needs-work` carry `text-slate-950` numbers.
    expect(contrastRatio(palette.slate[950], c.pointsPositive)).toBeGreaterThanOrEqual(AA_TEXT);
    expect(contrastRatio(palette.slate[950], c.pointsNeedsWork)).toBeGreaterThanOrEqual(AA_TEXT);
  });

  it('keyboard focus is visible on every surface it appears on', () => {
    for (const surface of ['background', 'card', 'raised', 'muted'] as const) {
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
