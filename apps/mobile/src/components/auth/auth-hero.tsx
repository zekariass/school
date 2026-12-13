import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { BandShapes } from '../band';
import { Text } from '../ui';

export interface AuthHeroProps {
  title: string;
  subtitle?: string | undefined;
  /** The picture of the screen in a soft tile (decoration, hidden from screen readers). */
  icon: SymbolViewProps['name'];
  /** The hero's own colour and its readable text colour; the primary colour when omitted. */
  background?: string | undefined;
  foreground?: string | undefined;
}

/**
 * The top of a sign-in screen: a rounded panel in the brand colour with soft round shapes, an icon tile beside the title, and one
 * line of help under them. Theme colours only, so it follows light and dark and a change of the brand colour; a screen for children may pass
 * the secondary colour and its own readable text colour.
 */
export function AuthHero({ title, subtitle, icon, background, foreground }: AuthHeroProps) {
  const { colors, radii, spacing } = useAppTheme();
  const bg = background ?? colors.primary;
  const ink = foreground ?? colors.primaryForeground;
  return (
    <View style={{ backgroundColor: bg, overflow: 'hidden', borderRadius: radii['2xl'], padding: spacing[5], gap: spacing[2] }}>
      <BandShapes color={ink} />
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{ width: 48, height: 48, borderRadius: radii.xl, alignItems: 'center', justifyContent: 'center', backgroundColor: 'rgba(255,255,255,0.22)' }}>
          <SymbolView name={icon} size={26} tintColor={ink} />
        </View>
        <Text variant="title" style={{ color: ink, flex: 1 }}>
          {title}
        </Text>
      </View>
      {subtitle ? <Text style={{ color: ink, opacity: 0.92 }}>{subtitle}</Text> : null}
    </View>
  );
}
