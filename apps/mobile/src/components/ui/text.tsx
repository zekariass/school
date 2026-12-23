import { Text as RNText, type TextProps as RNTextProps } from 'react-native';

import { fontScaleCap } from '@/lib/a11y/font-scale';
import { useAppTheme } from '@/lib/theme/theme-provider';
import type { TextVariant } from '@/lib/theme/typography';

export type TextTone = 'default' | 'muted' | 'tertiary' | 'primary' | 'destructive' | 'onPrimary';

export interface TextProps extends RNTextProps {
  variant?: TextVariant;
  tone?: TextTone;
  /**
   * The text sits in a fixed-size cell or a single-line chip (a calendar day, a roster tile, a tab-like label): it follows the
   * system font size only up to a lower cap (`fontScaleCap`), so the cell keeps working at the largest accessibility sizes.
   */
  dense?: boolean;
}

const HEADING_VARIANTS: ReadonlySet<TextVariant> = new Set(['display', 'title', 'title2', 'heading']);

export function Text({ variant = 'body', tone, dense = false, style, ...props }: TextProps) {
  const theme = useAppTheme();
  const { colors } = theme;
  const defaultTone: TextTone = variant === 'caption' || variant === 'overline' ? 'muted' : 'default';
  const color = {
    default: colors.foreground,
    muted: colors.mutedForeground,
    // `primary` is the brand fill of buttons; as text the brand colour is `brand` (the fill is 3.8:1 on the dark page).
    tertiary: colors.tertiaryForeground,
    primary: colors.brand,
    destructive: colors.destructive,
    onPrimary: colors.primaryForeground,
  }[tone ?? defaultTone];

  return (
    <RNText
      accessibilityRole={HEADING_VARIANTS.has(variant) ? 'header' : undefined}
      maxFontSizeMultiplier={fontScaleCap(variant, dense)}
      {...props}
      style={[{ color, ...theme.text(variant) }, style]}
    />
  );
}
