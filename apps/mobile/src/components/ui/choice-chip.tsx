import { SymbolView } from 'expo-symbols';
import type { ReactNode } from 'react';
import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './text';

export interface ChoiceChipProps {
  label: string;
  selected: boolean;
  onPress: () => void;
  /** `radio` (default) for one choice of several, `button` for a quick value, `checkbox` for several. */
  role?: 'radio' | 'button' | 'checkbox';
  accessibilityLabel?: string | undefined;
  /** A second, smaller line under the label (the lesson of a period). */
  detail?: string | undefined;
  disabled?: boolean;
  children?: ReactNode;
}

/**
 * One choice of a row of chips (a period, a status, a number of minutes): 40 pt tall (the touch area is kept at 44 pt by `hitSlop`),
 * a capsule, the raised fill and a 1.5 px border; the chosen one has the soft brand fill, a 2 px primary border, a check and the brand
 * text, so the choice never rests on colour alone.
 */
export function ChoiceChip({ label, selected, onPress, role = 'radio', accessibilityLabel, detail, disabled = false }: ChoiceChipProps) {
  const { colors, radiusRoles, controlHeights, minTouchTarget, spacing } = useAppTheme();
  const ink = selected ? colors.brand : colors.foreground;
  return (
    <Pressable
      accessibilityRole={role}
      accessibilityState={role === 'checkbox' ? { checked: selected, disabled } : { selected, disabled }}
      accessibilityLabel={accessibilityLabel ?? label}
      disabled={disabled}
      onPress={onPress}
      hitSlop={Math.max(0, Math.ceil((minTouchTarget - controlHeights.dense) / 2))}
      style={{
        minHeight: controlHeights.dense,
        justifyContent: 'center',
        paddingHorizontal: spacing[3],
        borderRadius: radiusRoles.button,
        borderWidth: selected ? 2 : 1.5,
        borderColor: selected ? colors.primary : colors.input,
        backgroundColor: selected ? colors.primarySoft : colors.raised,
        opacity: disabled ? 0.55 : 1,
      }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6 }}>
        {selected ? (
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
            <SymbolView name={{ ios: 'checkmark', android: 'check', web: 'check' }} size={14} tintColor={ink} />
          </View>
        ) : null}
        <Text dense variant="label" style={{ color: ink }}>
          {label}
        </Text>
      </View>
      {detail ? (
        <Text dense variant="caption" style={{ color: selected ? colors.brand : colors.mutedForeground }}>
          {detail}
        </Text>
      ) : null}
    </Pressable>
  );
}
