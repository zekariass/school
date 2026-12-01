import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Tint } from './feed/tint';
import { Text } from './ui';

export type TileTone = 'primary' | 'success' | 'info' | 'warning' | 'destructive';

export interface ActionTile {
  key: string;
  label: string;
  icon: SymbolViewProps['name'];
  tone: TileTone;
  onPress: () => void;
}

/**
 * Big friendly doors in two columns (the class page's actions). Each is one button with a soft tile in a theme colour; the
 * label alone names it for screen readers, the icon is decoration.
 */
export function ActionTiles({ tiles }: { tiles: readonly ActionTile[] }) {
  const { colors, radii, spacing, minTouchTarget, cardShadow, scheme } = useAppTheme();
  const toneColor: Record<TileTone, string> = {
    primary: colors.primary,
    success: colors.success,
    info: colors.info,
    warning: colors.warning,
    destructive: colors.destructive,
  };
  return (
    <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[3] }}>
      {tiles.map((tile) => (
        <Pressable
          key={tile.key}
          accessibilityRole="button"
          accessibilityLabel={tile.label}
          onPress={tile.onPress}
          style={({ pressed }) => ({
            width: '48%',
            minHeight: minTouchTarget * 2,
            borderRadius: radii.xl,
            padding: spacing[3],
            gap: spacing[2],
            justifyContent: 'center',
            backgroundColor: colors.card,
            borderWidth: scheme === 'dark' ? 1 : 0,
            borderColor: colors.border,
            boxShadow: scheme === 'dark' ? undefined : cardShadow,
            opacity: pressed ? 0.85 : 1,
          })}>
          <View
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={{ width: 44, height: 44, borderRadius: radii.lg, overflow: 'hidden', alignItems: 'center', justifyContent: 'center' }}>
            <Tint color={toneColor[tile.tone]} opacity={0.18} />
            <SymbolView name={tile.icon} size={24} tintColor={toneColor[tile.tone]} />
          </View>
          <Text variant="label" numberOfLines={2}>
            {tile.label}
          </Text>
        </Pressable>
      ))}
    </View>
  );
}
