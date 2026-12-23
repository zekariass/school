import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './text';

export interface RadioRowProps {
  label: string;
  selected: boolean;
  onPress: () => void;
  /** A second, smaller line under the label. */
  detail?: string | undefined;
  accessibilityLabel?: string | undefined;
  disabled?: boolean;
}

/**
 * One option of a list of exclusive choices in a sheet or form (what a transcript is for, why a report is filed, which learner): a
 * full-width row, at least 48 pt, with a round radio mark at the start, the label and an optional line of help. The chosen row has
 * the soft brand fill and a 2 px primary border and a filled mark, so the choice never rests on colour alone.
 */
export function RadioRow({ label, selected, onPress, detail, accessibilityLabel, disabled = false }: RadioRowProps) {
  const { colors, radiusRoles, spacing } = useAppTheme();
  return (
    <Pressable
      accessibilityRole="radio"
      accessibilityState={{ selected, checked: selected, disabled }}
      accessibilityLabel={accessibilityLabel ?? (detail ? `${label}. ${detail}` : label)}
      disabled={disabled}
      onPress={onPress}
      style={{
        minHeight: 48,
        flexDirection: 'row',
        alignItems: 'center',
        gap: spacing[3],
        paddingHorizontal: spacing[3],
        paddingVertical: spacing[2],
        borderRadius: radiusRoles.control,
        borderWidth: selected ? 2 : 1.5,
        borderColor: selected ? colors.primary : colors.input,
        backgroundColor: selected ? colors.primarySoft : colors.raised,
        opacity: disabled ? 0.55 : 1,
      }}>
      <View
        accessibilityElementsHidden
        importantForAccessibility="no-hide-descendants"
        style={{
          width: 22,
          height: 22,
          borderRadius: 11,
          borderWidth: 2,
          borderColor: selected ? colors.primary : colors.borderStrong,
          alignItems: 'center',
          justifyContent: 'center',
        }}>
        {selected ? <View style={{ width: 10, height: 10, borderRadius: 5, backgroundColor: colors.primary }} /> : null}
      </View>
      <View style={{ flex: 1, gap: 2 }}>
        <Text variant="label" style={{ color: selected ? colors.brand : colors.foreground }}>
          {label}
        </Text>
        {detail ? <Text variant="caption">{detail}</Text> : null}
      </View>
    </Pressable>
  );
}
