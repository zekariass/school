import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useState } from 'react';
import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text, useLargeText } from './ui';

export type TileTone = 'primary' | 'success' | 'info' | 'warning' | 'destructive';

export interface ActionTile {
  key: string;
  label: string;
  icon: SymbolViewProps['name'];
  /** The colour of the tile's icon and its soft background (each door has its own, the soft look). Default `primary`. */
  tone?: TileTone;
  onPress: () => void;
}

/**
 * Doors in two columns (the class page's actions), one column at large text sizes so a label is never cut. Each is one button on
 * the card surface with an icon in its own colour on that colour's soft tile; the label alone names it for screen readers, the icon is decoration. The tile width
 * comes from the measured row, so the two columns end exactly on the screen's side margin.
 */
export function ActionTiles({ tiles }: { tiles: readonly ActionTile[] }) {
  const { colors, radiusRoles, borderWidths, spacing, minTouchTarget } = useAppTheme();
  const large = useLargeText();
  const toneOf: Record<TileTone, { soft: string; ink: string }> = {
    primary: { soft: colors.primarySoft, ink: colors.brand },
    success: { soft: colors.successSoft, ink: colors.success },
    info: { soft: colors.infoSoft, ink: colors.info },
    warning: { soft: colors.warningSoft, ink: colors.warning },
    destructive: { soft: colors.dangerSoft, ink: colors.destructive },
  };
  const [rowWidth, setRowWidth] = useState(0);
  const columns = large ? 1 : 2;
  const gap = spacing[3];
  const width = rowWidth > 0 ? (rowWidth - gap * (columns - 1)) / columns - 0.01 : large ? '100%' : '48%';
  return (
    <View onLayout={(e) => setRowWidth(e.nativeEvent.layout.width)} style={{ flexDirection: 'row', flexWrap: 'wrap', gap }}>
      {tiles.map((tile) => (
        <Pressable
          key={tile.key}
          accessibilityRole="button"
          accessibilityLabel={tile.label}
          onPress={tile.onPress}
          style={({ pressed }) => ({
            width,
            minHeight: minTouchTarget * 2,
            borderRadius: radiusRoles.card,
            padding: spacing[3],
            gap: spacing[3],
            justifyContent: 'space-between',
            backgroundColor: pressed ? colors.pressed : colors.card,
            borderWidth: borderWidths.hairline,
            borderColor: colors.border,
          })}>
          <View
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={{ width: 44, height: 44, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: toneOf[tile.tone ?? 'primary'].soft }}>
            <SymbolView name={tile.icon} size={24} tintColor={toneOf[tile.tone ?? 'primary'].ink} />
          </View>
          <Text variant="label">
            {tile.label}
          </Text>
        </Pressable>
      ))}
    </View>
  );
}
