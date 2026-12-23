import { describe, expect, it } from 'vitest';

import { colors, controlHeights, radii, radiusRoles, shadows, typeScale, typography, type SemanticColors } from './tokens';

/** WCAG 2.x relative luminance / contrast ratio. */
function luminance(hex: string): number {
  const [r, g, b] = [1, 3, 5].map((i) => {
    const c = parseInt(hex.slice(i, i + 2), 16) / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  }) as [number, number, number];
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrast(a: string, b: string): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x) as [number, number];
  return (hi + 0.05) / (lo + 0.05);
}

const PAIRS: [keyof SemanticColors, keyof SemanticColors][] = [
  ['foreground', 'background'],
  ['cardForeground', 'card'],
  ['primaryForeground', 'primary'],
  ['secondaryForeground', 'secondary'],
  ['mutedForeground', 'muted'],
  ['accentForeground', 'accent'],
  ['destructiveForeground', 'destructive'],
];

describe.each(['light', 'dark'] as const)('%s theme', (mode) => {
  it.each(PAIRS)('%s on %s meets WCAG AA for UI text (≥ 3:1)', (fg, bg) => {
    expect(contrast(colors[mode][fg], colors[mode][bg])).toBeGreaterThanOrEqual(3);
  });

  it('body text meets WCAG AA (≥ 4.5:1)', () => {
    expect(contrast(colors[mode].foreground, colors[mode].background)).toBeGreaterThanOrEqual(4.5);
    expect(contrast(colors[mode].mutedForeground, colors[mode].background)).toBeGreaterThanOrEqual(4.5);
  });
});

describe('new look', () => {
  it('has the same roles in light and dark, all as #RRGGBB', () => {
    expect(Object.keys(colors.dark).sort()).toEqual(Object.keys(colors.light).sort());
    for (const mode of ['light', 'dark'] as const) {
      for (const [name, value] of Object.entries(colors[mode])) expect(value, `${mode}.${name}`).toMatch(/^#[0-9A-F]{6}$/);
    }
  });

  it('uses the brand values of the soft look (violet primary, lavender-white page, deep navy dark)', () => {
    expect(colors.dark.primary).toBe('#6C4BFF');
    expect(colors.light.primary).toBe('#5B3BF0');
    expect(colors.light.background).toBe('#F6F5FB');
    expect(colors.dark.background).toBe('#0B1022');
    expect(colors.dark.card).toBe('#161C33');
    expect(colors.dark.raised).toBe('#1A2038');
    expect(colors.light.highlight).toBe(colors.dark.highlight);
    // shadcn aliases follow the roles
    for (const mode of ['light', 'dark'] as const) {
      const c = colors[mode];
      expect(c.accent).toBe(c.primarySoft);
      expect(c.accentForeground).toBe(c.brand);
      expect(c.muted).toBe(c.raised);
      // second buttons are the pale brand tint with brand text, not a grey box
      expect(c.secondary).toBe(c.primarySoft);
      expect(c.secondaryForeground).toBe(c.brand);
    }
  });

  it('has capsule buttons and tags, rounded fields, cards and sheets, and flat surfaces', () => {
    expect(radiusRoles).toEqual({ tag: 9999, control: 12, button: 9999, card: 20, sheet: 28 });
    expect(Math.max(...Object.values(radii).filter((r) => r !== 9999))).toBe(radiusRoles.sheet);
    expect(shadows.card).toBe('none');
    expect(shadows.raised).toBe('none');
  });

  it('has the control heights of the design', () => {
    expect(controlHeights).toEqual({ primary: 56, default: 48, dense: 40 });
  });

  it('has the named text styles of concept 2, headings in Schibsted Grotesk', () => {
    const sized = Object.fromEntries(Object.entries(typeScale).map(([k, t]) => [k, `${t.size}/${t.lineHeight}`]));
    expect(sized).toMatchObject({
      display: '38/42',
      title1: '30/36',
      title2: '24/30',
      heading: '20/26',
      body: '17/26',
      callout: '15/22',
      label: '16/22',
      caption: '13/18',
      overline: '12/16',
      button: '17/22',
    });
    for (const name of ['display', 'title1', 'title2', 'heading'] as const) expect(typeScale[name].family).toBe('heading');
    for (const name of ['body', 'callout', 'label', 'caption', 'overline', 'button'] as const) expect(typeScale[name].family).toBe('text');
    expect(typeScale.overline).toMatchObject({ uppercase: true, tracking: 0.08, weight: 'bold' });
    expect(typography.fontFamily.heading[0]).toBe('Schibsted Grotesk');
    expect(typography.fontFamily.sans[0]).toBe('Inter');
  });
});
