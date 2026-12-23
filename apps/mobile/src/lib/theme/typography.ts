import { typeScale, type TypeFamily, type TypeWeight } from '@school/design-tokens';
import { scriptOfLocale } from '@school/i18n';

export type FontWeightName = TypeWeight;
export type FontScript = 'latin' | 'ethiopic';
export type FontPlatform = 'ios' | 'android';
/** `heading` is Nunito (display, titles, headings, labels, buttons and overlines: the rounded, friendly face), `text` is Inter (reading text). Amharic uses Noto Sans Ethiopic for both. */
export type FontRole = TypeFamily;

/**
 * Embedded font faces (expo-font config plugin in app.json). Android registers a family per file name; iOS uses each
 * file's PostScript name. Latin text has four weights, Latin headings three (SemiBold, Bold, ExtraBold), Noto Sans Ethiopic five.
 */
const LATIN_TEXT = {
  regular: { ios: 'Inter-Regular', android: 'Inter_400Regular' },
  medium: { ios: 'Inter-Medium', android: 'Inter_500Medium' },
  semibold: { ios: 'Inter-SemiBold', android: 'Inter_600SemiBold' },
  bold: { ios: 'Inter-Bold', android: 'Inter_700Bold' },
  // Inter ExtraBold is not embedded (no style of the design uses it): the nearest face is Bold.
  extrabold: { ios: 'Inter-Bold', android: 'Inter_700Bold' },
} as const satisfies Record<FontWeightName, Record<FontPlatform, string>>;

const LATIN_HEADING = {
  // Nunito Regular and Medium are not embedded: rounded text below SemiBold reads thin, so those weights use SemiBold.
  regular: { ios: 'Nunito-SemiBold', android: 'Nunito_600SemiBold' },
  medium: { ios: 'Nunito-SemiBold', android: 'Nunito_600SemiBold' },
  semibold: { ios: 'Nunito-SemiBold', android: 'Nunito_600SemiBold' },
  bold: { ios: 'Nunito-Bold', android: 'Nunito_700Bold' },
  extrabold: { ios: 'Nunito-ExtraBold', android: 'Nunito_800ExtraBold' },
} as const satisfies Record<FontWeightName, Record<FontPlatform, string>>;

const ETHIOPIC = {
  regular: { ios: 'NotoSansEthiopic-Regular', android: 'NotoSansEthiopic_400Regular' },
  medium: { ios: 'NotoSansEthiopic-Medium', android: 'NotoSansEthiopic_500Medium' },
  semibold: { ios: 'NotoSansEthiopic-SemiBold', android: 'NotoSansEthiopic_600SemiBold' },
  bold: { ios: 'NotoSansEthiopic-Bold', android: 'NotoSansEthiopic_700Bold' },
  extrabold: { ios: 'NotoSansEthiopic-ExtraBold', android: 'NotoSansEthiopic_800ExtraBold' },
} as const satisfies Record<FontWeightName, Record<FontPlatform, string>>;

/** A language written in the Ethiopic script uses Noto Sans Ethiopic first; everything else uses Nunito and Inter. Chosen by the script of the language (`@school/i18n`), not by its code. */
export function scriptForLocale(locale: string): FontScript {
  return scriptOfLocale(locale) === 'Ethi' ? 'ethiopic' : 'latin';
}

export function fontFamilyFor(script: FontScript, weight: FontWeightName, platform: FontPlatform, role: FontRole = 'text'): string {
  if (script === 'ethiopic') return ETHIOPIC[weight][platform];
  if (role === 'heading') return LATIN_HEADING[weight][platform];
  return LATIN_TEXT[weight][platform];
}

/** Every text style of the new look (the `C2/` styles). `title` is Title 1; the old five names keep working. */
export type TextVariant = 'display' | 'title' | 'title2' | 'heading' | 'body' | 'callout' | 'label' | 'caption' | 'overline' | 'button';

/**
 * Variants that use the rounded heading face on the phone although the shared scale calls them text: short, bold interface words
 * (labels, buttons, overlines) carry the friendly look; reading text (body, callout, caption) stays in Inter.
 */
const ROUNDED_VARIANTS: ReadonlySet<TextVariant> = new Set(['label', 'button', 'overline']);

/** Which named style of the design tokens each variant is. */
const VARIANT_STYLE = {
  display: typeScale.display,
  title: typeScale.title1,
  title2: typeScale.title2,
  heading: typeScale.heading,
  body: typeScale.body,
  callout: typeScale.callout,
  label: typeScale.label,
  caption: typeScale.caption,
  overline: typeScale.overline,
  button: typeScale.button,
} as const satisfies Record<TextVariant, (typeof typeScale)[keyof typeof typeScale]>;

export interface TextStyleSpec {
  fontFamily: string;
  fontSize: number;
  /** Absolute line height in px (RN needs px). */
  lineHeight: number;
  /** Letter spacing in px (RN takes px, the tokens say em); only set for styles that have tracking. */
  letterSpacing?: number;
  /** Set only for styles in capitals (overline). */
  textTransform?: 'uppercase';
}

/** Extra leading of Ethiopic text, in lines of the font size: Ethiopic glyphs are tall, so Amharic needs more room than Latin. */
const ETHIOPIC_EXTRA_LEADING = 0.1;

/** Typography for a text variant: size, line height and weight from the design tokens, the face from the script of the language. */
export function textStyleFor(variant: TextVariant, locale: string, platform: FontPlatform): TextStyleSpec {
  const token = VARIANT_STYLE[variant];
  const script = scriptForLocale(locale);
  const rounded = ROUNDED_VARIANTS.has(variant);
  // Rounded labels are bold in Latin (Nunito SemiBold is too light for a 16 pt label); Ethiopic keeps the scale's weight.
  const weight = rounded && script === 'latin' && token.weight === 'semibold' ? 'bold' : token.weight;
  const lineHeight = script === 'ethiopic' ? Math.round(token.size * (token.lineHeight / token.size + ETHIOPIC_EXTRA_LEADING)) : token.lineHeight;
  return {
    fontFamily: fontFamilyFor(script, weight, platform, rounded ? 'heading' : token.family),
    fontSize: token.size,
    lineHeight,
    ...(token.tracking ? { letterSpacing: Math.round(token.tracking * token.size * 100) / 100 } : {}),
    ...(token.uppercase ? { textTransform: 'uppercase' as const } : {}),
  };
}
