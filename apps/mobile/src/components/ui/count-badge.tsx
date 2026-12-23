import { View, type StyleProp, type ViewStyle } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './text';

export type CountBadgeTone = 'destructive' | 'primary' | 'muted';

/**
 * A small count ("3", "99+") on a button's corner or at the end of a row. Its text is dense (it follows the system size only
 * up to the low cap), and the pill grows with the text instead of clipping it. Decoration: the owner's label says the count.
 */
export function CountBadge({ label, tone = 'destructive', style }: { label: string; tone?: CountBadgeTone; style?: StyleProp<ViewStyle> }) {
  const { colors, text } = useAppTheme();
  const fill = tone === 'destructive' ? colors.destructive : tone === 'primary' ? colors.primary : colors.mutedForeground;
  const ink = tone === 'destructive' ? colors.destructiveForeground : colors.primaryForeground;
  return (
    <View
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={[{ minWidth: 20, minHeight: 20, paddingHorizontal: 5, borderRadius: 10, backgroundColor: fill, alignItems: 'center', justifyContent: 'center' }, style]}>
      <Text variant="caption" dense style={{ color: ink, fontSize: 12, lineHeight: 16, fontFamily: text('button').fontFamily }}>
        {label}
      </Text>
    </View>
  );
}
