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
  /** A short uppercase label above the title (the section or the school). */
  overline?: string | null | undefined;
  /** The section's icon, in a soft primary tile before the title (decoration). Tab roots show none. */
  icon?: SymbolViewProps['name'] | undefined;
  /** Instead of the icon tile: a picture (a child's avatar, the person's own). */
  leading?: ReactNode;
  /** Controls at the end of the header (the notification and announcement buttons). */
  trailing?: ReactNode;
  /** A coloured band instead of the plain header, with its readable text colour (a school's or a class's own colour). Rarely used. */
  background?: string | undefined;
  foreground?: string | undefined;
}

/**
 * The header of a screen: the title (Title 1, bold, left-aligned) with an optional overline above and one line of help below,
 * and the account buttons at its end (with a `leading` picture as well, the picture and the buttons share the top line and the
 * title takes the full width below). It has no band: the page colour shows through. Only a caller that passes its own `background`
 * gets a filled header (text in `foreground`).
 */
export function ScreenBand({ title, subtitle, overline, icon, leading, trailing, background, foreground }: ScreenBandProps) {
  const { colors, radiusRoles, spacing } = useAppTheme();
  const filled = background !== undefined;
  const ink = filled ? (foreground ?? colors.primaryForeground) : colors.foreground;
  const quiet = filled ? ink : colors.mutedForeground;
  const words = (
    <View style={{ flex: 1, gap: 2 }}>
      {overline ? (
        <Text variant="overline" numberOfLines={1} style={{ color: quiet }}>
          {overline}
        </Text>
      ) : null}
      <Text variant="title" numberOfLines={2} style={{ color: ink }}>
        {title}
      </Text>
      {subtitle ? (
        <Text variant="callout" numberOfLines={3} style={{ color: quiet }}>
          {subtitle}
        </Text>
      ) : null}
    </View>
  );
  const end = trailing ? <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>{trailing}</View> : null;
  const frame = filled
    ? { backgroundColor: background, borderRadius: radiusRoles.card, overflow: 'hidden' as const, paddingVertical: spacing[4], paddingStart: spacing[4], paddingEnd: spacing[3] }
    : { paddingVertical: spacing[2] };
  if (leading && trailing) {
    // A picture and the buttons share the top line and the name gets the whole width below, so a name never wraps beside them.
    return (
      <View style={{ gap: spacing[3], ...frame }}>
        {filled ? <BandShapes color={ink} /> : null}
        <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: spacing[3] }}>
          <View>{leading}</View>
          {end}
        </View>
        <View style={{ flexDirection: 'row' }}>{words}</View>
      </View>
    );
  }
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], ...frame }}>
      {filled ? <BandShapes color={ink} /> : null}
      {leading ? (
        <View>{leading}</View>
      ) : icon ? (
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{ width: 44, height: 44, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: filled ? 'rgba(255,255,255,0.22)' : colors.primarySoft }}>
          <SymbolView name={icon} size={24} tintColor={filled ? ink : colors.brand} />
        </View>
      ) : null}
      {words}
      {end}
    </View>
  );
}
