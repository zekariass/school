import { describe, expect, it } from 'vitest';

import { colors, type SemanticColors } from '@school/design-tokens';

import { AVATAR_PALETTE } from '@/lib/people/avatar';

import { AA_LARGE_OR_UI, AA_TEXT, contrastRatio, relativeLuminance } from './contrast';

type Token = keyof SemanticColors;
type Pair = { fg: Token; bg: Token; what: string };

/**
 * The pairs the phone really draws (`ui/text.tsx` tones, `ui/button.tsx`, the tab bar, chips, banners, the points bubbles):
 * text on its surface needs 4.5:1, the parts of a control that carry meaning (borders of inputs, focus ring, state fills) 3:1.
 * A failing pair is a token decision (docs/Implementation_Plan.md, M14c): fix it in `packages/design-tokens/src/tokens.ts`
 * and run `npm run codegen`, never by editing generated files and never by loosening this list.
 */
const TEXT_PAIRS: Pair[] = [
  { fg: 'foreground', bg: 'background', what: 'default text on the page' },
  { fg: 'foreground', bg: 'card', what: 'default text on a card' },
  { fg: 'foreground', bg: 'muted', what: 'default text on a muted surface' },
  { fg: 'mutedForeground', bg: 'background', what: 'caption on the page' },
  { fg: 'mutedForeground', bg: 'card', what: 'caption on a card (and the tab bar labels)' },
  { fg: 'mutedForeground', bg: 'muted', what: 'caption on a muted surface' },
  { fg: 'primary', bg: 'background', what: 'primary text and ghost button label on the page' },
  { fg: 'primary', bg: 'card', what: 'primary text on a card (selected tab label)' },
  { fg: 'primary', bg: 'muted', what: 'primary text on a muted surface' },
  { fg: 'primaryForeground', bg: 'primary', what: 'primary button label, selected segment' },
  { fg: 'secondaryForeground', bg: 'secondary', what: 'secondary button label' },
  { fg: 'accentForeground', bg: 'accent', what: 'chips and tints' },
  { fg: 'destructive', bg: 'background', what: 'error text and destructive button label on the page' },
  { fg: 'destructive', bg: 'card', what: 'error text on a card' },
  { fg: 'destructive', bg: 'muted', what: 'problem banner title (muted surface)' },
  { fg: 'destructiveForeground', bg: 'destructive', what: 'unread badge' },
];

const UI_PAIRS: Pair[] = [
  { fg: 'primary', bg: 'background', what: 'selected outlines' },
  { fg: 'ring', bg: 'background', what: 'focus ring' },
  { fg: 'destructive', bg: 'background', what: 'error border of an input' },
  { fg: 'input', bg: 'card', what: 'border of a text input' },
  { fg: 'success', bg: 'background', what: 'success icon' },
  { fg: 'info', bg: 'background', what: 'info icon' },
  { fg: 'pointsPositive', bg: 'background', what: 'positive points bubble' },
  { fg: 'pointsNeedsWork', bg: 'background', what: 'needs-work points bubble' },
];

// Text pairs the points screens draw as small captions (`category-tile.tsx`): success and needs-work on a card.
TEXT_PAIRS.push(
  { fg: 'success', bg: 'card', what: 'positive points caption on a card' },
  { fg: 'pointsNeedsWork', bg: 'card', what: 'needs-work points caption on a card' },
);

/**
 * Token debt found by M14c and NOT fixed, because the fix changes how every input, bubble or caption looks (the owner decides,
 * U-46). Each entry is asserted to still fail, so fixing the token makes the test ask for the entry to be removed.
 *   input border (light #CBD5E1 on white 1.5:1, dark 1.7:1): fix `input` to slate 500 in both modes (4.8:1 light, 3.7:1 dark).
 *   success text (meadow 600, 3.7:1) and needs-work text (coral 500, 3.4:1) as small captions: use meadow 700 / coral 700 for text.
 *   points bubbles (meadow 500 on the page, 2.4:1) are fills that carry a white or dark number, so the number is what is read.
 */
const KNOWN_DEBT = new Set([
  'light:input:card:ui',
  'dark:input:card:ui',
  'light:success:card:text',
  'light:pointsNeedsWork:card:text',
  'light:pointsPositive:background:ui',
  'light:pointsNeedsWork:background:ui',
]);

function check(mode: 'light' | 'dark', kind: 'text' | 'ui', { fg, bg }: Pair): { id: string; ratio: number; need: number } {
  const c = colors[mode];
  return { id: `${mode}:${fg}:${bg}:${kind}`, ratio: contrastRatio(c[fg], c[bg]), need: kind === 'text' ? AA_TEXT : AA_LARGE_OR_UI };
}

describe.each(['light', 'dark'] as const)('colour contrast, %s', (mode) => {
  it.each(TEXT_PAIRS)('text: $what ($fg on $bg) is at least 4.5:1', (pair) => {
    const { id, ratio, need } = check(mode, 'text', pair);
    if (KNOWN_DEBT.has(id)) expect(ratio, `${id} is fixed: remove it from KNOWN_DEBT`).toBeLessThan(need);
    else expect(ratio, id).toBeGreaterThanOrEqual(need);
  });

  it.each(UI_PAIRS)('UI: $what ($fg on $bg) is at least 3:1', (pair) => {
    const { id, ratio, need } = check(mode, 'ui', pair);
    if (KNOWN_DEBT.has(id)) expect(ratio, `${id} is fixed: remove it from KNOWN_DEBT`).toBeLessThan(need);
    else expect(ratio, id).toBeGreaterThanOrEqual(need);
  });
});

it('only names debt that the lists above really contain', () => {
  const ids = new Set(
    (['light', 'dark'] as const).flatMap((mode) => [...TEXT_PAIRS.map((p) => check(mode, 'text', p).id), ...UI_PAIRS.map((p) => check(mode, 'ui', p).id)]),
  );
  expect([...KNOWN_DEBT].filter((id) => !ids.has(id))).toEqual([]);
});

describe('placeholder avatars', () => {
  it.each(AVATAR_PALETTE)('white initials on %s are at least 4.5:1', (background) => {
    expect(contrastRatio('#FFFFFF', background)).toBeGreaterThanOrEqual(AA_TEXT);
  });
});

describe('contrast maths', () => {
  it('knows black and white', () => {
    expect(relativeLuminance('#000000')).toBe(0);
    expect(relativeLuminance('#FFFFFF')).toBeCloseTo(1, 5);
    expect(contrastRatio('#000000', '#FFFFFF')).toBeCloseTo(21, 5);
    expect(contrastRatio('#FFFFFF', '#000000')).toBeCloseTo(21, 5);
  });
  it('is 1 for identical colours and rejects non-hex colours', () => {
    expect(contrastRatio('#7C3AED', '#7C3AED')).toBe(1);
    expect(() => relativeLuminance('rgb(0,0,0)')).toThrow();
  });
  it('matches a published reference value (#767676 on white is 4.54:1)', () => {
    expect(contrastRatio('#767676', '#FFFFFF')).toBeCloseTo(4.54, 2);
  });
});
