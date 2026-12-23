import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

export interface ChipOption<T extends string> {
  value: T;
  label: string;
}

/**
 * Wrapped chips, 40 pt tall, radius 6. A selected chip has the soft brand fill, a 2 px primary border and a checkmark (so the state never rests on colour alone); `multiple` chips switch on and off,
 * single ones behave as a radio group where choosing the chosen one again clears it when `clearable`.
 */
export function ChipSelect<T extends string>({
  options,
  selected,
  onChange,
  accessibilityLabel,
  multiple = false,
  clearable = false,
}: {
  options: readonly ChipOption<T>[];
  selected: readonly T[];
  onChange: (next: T[]) => void;
  accessibilityLabel: string;
  multiple?: boolean;
  clearable?: boolean;
}) {
  const { colors, radiusRoles, controlHeights, minTouchTarget, spacing } = useAppTheme();
  return (
    <View accessibilityRole={multiple ? undefined : 'radiogroup'} accessibilityLabel={accessibilityLabel} style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
      {options.map((option) => {
        const on = selected.includes(option.value);
        const ink = on ? colors.brand : colors.foreground;
        return (
          <Pressable
            key={option.value}
            accessibilityRole={multiple ? 'checkbox' : 'radio'}
            accessibilityState={multiple ? { checked: on } : { selected: on }}
            accessibilityLabel={option.label}
            onPress={() => {
              if (multiple) onChange(on ? selected.filter((value) => value !== option.value) : [...selected, option.value]);
              else onChange(on ? (clearable ? [] : [option.value]) : [option.value]);
            }}
            hitSlop={Math.max(0, Math.ceil((minTouchTarget - controlHeights.dense) / 2))}
            style={{
              minHeight: controlHeights.dense,
              paddingHorizontal: spacing[3],
              flexDirection: 'row',
              alignItems: 'center',
              gap: 6,
              borderRadius: radiusRoles.control,
              // Selected: the soft brand fill, a 2 px primary border and a check.
              borderWidth: on ? 2 : 1.5,
              borderColor: on ? colors.primary : colors.input,
              backgroundColor: on ? colors.primarySoft : colors.raised,
            }}>
            {on ? (
              <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
                <SymbolView name={{ ios: 'checkmark', android: 'check', web: 'check' } as SymbolViewProps['name']} size={14} tintColor={ink} />
              </View>
            ) : null}
            <Text dense variant="label" style={{ color: ink }}>
              {option.label}
            </Text>
          </Pressable>
        );
      })}
    </View>
  );
}
