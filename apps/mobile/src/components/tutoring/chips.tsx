import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

export interface ChipOption<T extends string> {
  value: T;
  label: string;
}

/**
 * Wrapped chips. `multiple` chips switch on and off (a checkmark as well as a fill, so the state never rests on colour alone);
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
  const { colors, radii, minTouchTarget, spacing } = useAppTheme();
  return (
    <View accessibilityRole={multiple ? undefined : 'radiogroup'} accessibilityLabel={accessibilityLabel} style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
      {options.map((option) => {
        const on = selected.includes(option.value);
        const ink = on ? colors.primaryForeground : colors.foreground;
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
            style={{
              minHeight: minTouchTarget,
              paddingHorizontal: spacing[3],
              flexDirection: 'row',
              alignItems: 'center',
              gap: 6,
              borderRadius: radii.full,
              borderWidth: 1,
              borderColor: on ? colors.primary : colors.border,
              backgroundColor: on ? colors.primary : colors.card,
            }}>
            {on && multiple ? (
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
