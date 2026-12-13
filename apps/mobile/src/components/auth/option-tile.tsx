import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

export interface OptionTileProps {
  icon: SymbolViewProps['name'];
  title: string;
  hint: string;
  /** What a screen reader says: the full sentence, where the tile shows two short lines. */
  accessibilityLabel: string;
  onPress: () => void;
  disabled?: boolean;
}

/** A square-ish card for another way in (a student's class code, a parent's printed code): icon, a short title and one line of help. */
export function OptionTile({ icon, title, hint, accessibilityLabel, onPress, disabled = false }: OptionTileProps) {
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      accessibilityState={{ disabled }}
      disabled={disabled}
      onPress={onPress}
      style={({ pressed }) => ({
        flex: 1,
        minHeight: minTouchTarget * 2,
        gap: spacing[2],
        padding: spacing[4],
        borderRadius: radii['2xl'],
        borderWidth: 1,
        borderColor: colors.border,
        backgroundColor: pressed ? colors.muted : colors.card,
        opacity: disabled ? 0.55 : 1,
      })}>
      <View
        accessibilityElementsHidden
        importantForAccessibility="no-hide-descendants"
        style={{ width: 40, height: 40, borderRadius: radii.lg, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.accent }}>
        <SymbolView name={icon} size={22} tintColor={colors.primary} />
      </View>
      <View style={{ gap: 2 }}>
        <Text variant="label">{title}</Text>
        <Text variant="caption">{hint}</Text>
      </View>
    </Pressable>
  );
}
