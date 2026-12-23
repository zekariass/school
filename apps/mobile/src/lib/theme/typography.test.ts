import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { typeScale } from '@school/design-tokens';

import { fontFamilyFor, scriptForLocale, textStyleFor, type TextVariant } from './typography';

const VARIANTS: TextVariant[] = ['display', 'title', 'title2', 'heading', 'body', 'callout', 'label', 'caption', 'overline', 'button'];

describe('typography', () => {
  it('uses the Ethiopic face for Amharic and Inter or Schibsted Grotesk otherwise', () => {
    expect(scriptForLocale('am')).toBe('ethiopic');
    expect(scriptForLocale('en')).toBe('latin');
    // chosen by the script of the language, so a language the app has no catalog for is Latin
    expect(scriptForLocale('am-ET')).toBe('ethiopic');
    expect(scriptForLocale('sw')).toBe('latin');
    expect(textStyleFor('body', 'en', 'ios').fontFamily).toBe('Inter-Regular');
    expect(textStyleFor('body', 'am', 'android').fontFamily).toBe('NotoSansEthiopic_400Regular');
    expect(textStyleFor('title', 'en', 'ios').fontFamily).toBe('SchibstedGrotesk-Bold');
    expect(textStyleFor('title', 'am', 'ios').fontFamily).toBe('NotoSansEthiopic-Bold');
  });

  it('has a bold face of the body family (the feed sets a headline in it, never in the heading face)', () => {
    expect(textStyleFor('button', 'en', 'ios').fontFamily).toBe('Inter-Bold');
    expect(textStyleFor('button', 'en', 'android').fontFamily).toBe('Inter_700Bold');
    expect(textStyleFor('button', 'am', 'ios').fontFamily).toBe('NotoSansEthiopic-Bold');
    expect(textStyleFor('button', 'en', 'ios').fontFamily).not.toBe(textStyleFor('heading', 'en', 'ios').fontFamily);
    const post = readFileSync(join(__dirname, '..', '..', 'components', 'feed', 'post-card.tsx'), 'utf8');
    expect(post).toContain("theme.text('button').fontFamily");
    expect(post).not.toContain("theme.text('heading').fontFamily");
  });

  it('maps font names per platform', () => {
    expect(fontFamilyFor('latin', 'bold', 'ios')).toBe('Inter-Bold');
    expect(fontFamilyFor('latin', 'bold', 'android')).toBe('Inter_700Bold');
    expect(fontFamilyFor('latin', 'bold', 'android', 'heading')).toBe('SchibstedGrotesk_700Bold');
    expect(fontFamilyFor('latin', 'extrabold', 'ios', 'heading')).toBe('SchibstedGrotesk-ExtraBold');
    expect(fontFamilyFor('latin', 'medium', 'ios')).toBe('Inter-Medium');
    expect(fontFamilyFor('ethiopic', 'medium', 'android')).toBe('NotoSansEthiopic_500Medium');
  });

  it('has the sizes and line heights of the new look for Latin text', () => {
    const sized = Object.fromEntries(VARIANTS.map((v) => [v, textStyleFor(v, 'en', 'ios')]));
    const pair = (v: TextVariant) => `${sized[v]!.fontSize}/${sized[v]!.lineHeight}`;
    expect(pair('display')).toBe('38/42');
    expect(pair('title')).toBe('30/36');
    expect(pair('title2')).toBe('24/30');
    expect(pair('heading')).toBe('20/26');
    expect(pair('body')).toBe('17/26');
    expect(pair('callout')).toBe('15/22');
    expect(pair('label')).toBe('16/22');
    expect(pair('caption')).toBe('13/18');
    expect(pair('overline')).toBe('12/16');
    expect(pair('button')).toBe('17/22');
  });

  it('sets headings in Schibsted Grotesk and the rest in Inter', () => {
    for (const v of ['display', 'title', 'title2', 'heading'] as const) expect(textStyleFor(v, 'en', 'ios').fontFamily).toMatch(/^SchibstedGrotesk-/);
    for (const v of ['body', 'callout', 'label', 'caption', 'overline', 'button'] as const) expect(textStyleFor(v, 'en', 'ios').fontFamily).toMatch(/^Inter-/);
    expect(textStyleFor('display', 'en', 'ios').fontFamily).toBe('SchibstedGrotesk-ExtraBold');
    expect(textStyleFor('label', 'en', 'ios').fontFamily).toBe('Inter-SemiBold');
    expect(textStyleFor('caption', 'en', 'ios').fontFamily).toBe('Inter-Medium');
    expect(textStyleFor('button', 'en', 'ios').fontFamily).toBe('Inter-Bold');
  });

  it('only the overline is uppercase with +8% tracking', () => {
    const overline = textStyleFor('overline', 'en', 'ios');
    expect(overline.textTransform).toBe('uppercase');
    expect(overline.letterSpacing).toBeCloseTo(0.96, 5);
    for (const v of VARIANTS.filter((x) => x !== 'overline')) {
      const style = textStyleFor(v, 'en', 'ios');
      expect(style.textTransform).toBeUndefined();
      expect(style.letterSpacing).toBeUndefined();
    }
  });

  it('gives Amharic taller lines than English at the same size, for every style', () => {
    for (const v of VARIANTS) {
      const en = textStyleFor(v, 'en', 'ios');
      const am = textStyleFor(v, 'am', 'ios');
      expect(am.fontSize, v).toBe(en.fontSize);
      expect(am.lineHeight, v).toBeGreaterThan(en.lineHeight);
    }
    expect(textStyleFor('body', 'en', 'ios').lineHeight).toBe(typeScale.body.lineHeight);
  });
});
