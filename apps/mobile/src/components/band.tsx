import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import type { ReactNode } from 'react';
import { View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './ui';

/** Soft clouds made of circles, in the band's text colour at low strength: decoration only, hidden from screen readers. */
export function BandShapes({ color }: { color: string }) {
  const circle = (size: number, top: number, end: number) => (
    <View style={{ position: 'absolute', top, end, width: size, height: size, borderRadius: size / 2, backgroundColor: color, opacity: 0.12 }} />
  );
  return (
    <View pointerEvents="none" accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ position: 'absolute', top: 0, left: 0, right: 0, bottom: 0 }}>
      {circle(120, -40, 60)}
      {circle(80, 10, 20)}
      {circle(60, 60, 130)}
    </View>
  );
}

export interface ScreenBandProps {
  title: string;
  subtitle?: string | null | undefined;
  /** The section's icon, in a soft tile beside the title (decoration). */
  icon?: SymbolViewProps['name'] | undefined;
  /** Instead of the icon tile: a picture (a child's avatar, the person's own). */
  leading?: ReactNode;
  /** Controls at the end of the band (draw them `onBand`). */
  trailing?: ReactNode;
  /** The band's own colour and its readable text colour; the primary colour when omitted. */
  background?: string | undefined;
  foreground?: string | undefined;
}

/**
 * The header of a screen: the title (and one line of help) on the primary colour with soft round shapes, and the account
 * buttons at its end. Colours come from the theme, so it follows light and dark and a change of the brand colour.
 */
export function ScreenBand({ title, subtitle, icon, leading, trailing, background, foreground }: ScreenBandProps) {
  const { colors, radii, spacing } = useAppTheme();
  const bg = background ?? colors.primary;
  const ink = foreground ?? colors.primaryForeground;
  return (
    <View
      style={{
        backgroundColor: bg,
        overflow: 'hidden',
        borderRadius: radii['2xl'],
        paddingVertical: spacing[4],
        paddingStart: spacing[5],
        paddingEnd: spacing[2],
        flexDirection: 'row',
        alignItems: 'center',
        gap: spacing[3],
      }}>
      <BandShapes color={ink} />
      {leading ? <View>{leading}</View> : icon ? (
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{ width: 44, height: 44, borderRadius: radii.lg, alignItems: 'center', justifyContent: 'center', backgroundColor: 'rgba(255,255,255,0.22)' }}>
          <SymbolView name={icon} size={24} tintColor={ink} />
        </View>
      ) : null}
      <View style={{ flex: 1, gap: 2 }}>
        <Text variant="title" numberOfLines={2} style={{ color: ink }}>
          {title}
        </Text>
        {subtitle ? (
          <Text variant="caption" numberOfLines={3} style={{ color: ink, opacity: 0.92 }}>
            {subtitle}
          </Text>
        ) : null}
      </View>
      {trailing ? <View style={{ flexDirection: 'row', alignItems: 'center' }}>{trailing}</View> : null}
    </View>
  );
}
