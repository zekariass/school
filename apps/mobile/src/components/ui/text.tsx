import { Text as RNText, type TextProps as RNTextProps } from 'react-native';

import { fontScaleCap } from '@/lib/a11y/font-scale';
import { useAppTheme } from '@/lib/theme/theme-provider';
import type { TextVariant } from '@/lib/theme/typography';

export type TextTone = 'default' | 'muted' | 'primary' | 'destructive' | 'onPrimary';

export interface TextProps extends RNTextProps {
  variant?: TextVariant;
  tone?: TextTone;
  /**
   * The text sits in a fixed-size cell or a single-line chip (a calendar day, a roster tile, a tab-like label): it follows the
   * system font size only up to a lower cap (`fontScaleCap`), so the cell keeps working at the largest accessibility sizes.
   */
  dense?: boolean;
}

export function Text({ variant = 'body', tone, dense = false, style, ...props }: TextProps) {
  const theme = useAppTheme();
  const { colors } = theme;
  const defaultTone: TextTone = variant === 'caption' ? 'muted' : 'default';
  const color = {
    default: colors.foreground,
    muted: colors.mutedForeground,
    primary: colors.primary,
    destructive: colors.destructive,
    onPrimary: colors.primaryForeground,
  }[tone ?? defaultTone];

  return (
    <RNText
      accessibilityRole={variant === 'title' || variant === 'heading' ? 'header' : undefined}
      maxFontSizeMultiplier={fontScaleCap(variant, dense)}
      {...props}
      style={[{ color, ...theme.text(variant) }, style]}
    />
  );
}
