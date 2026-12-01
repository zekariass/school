import { Pressable, ScrollView, View } from 'react-native';

import { Text } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

export interface Choice<T extends string | number | null> {
  readonly value: T;
  readonly label: string;
}

/** A row of big, one-tap choices (one selected): a radio group with VoiceOver/TalkBack roles. */
export function ChoiceChips<T extends string | number | null>({
  label,
  hint,
  options,
  value,
  onChange,
}: {
  label: string;
  hint?: string;
  options: readonly Choice<T>[];
  value: T;
  onChange: (value: T) => void;
}) {
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  return (
    <View style={{ gap: spacing[1] }}>
      <Text variant="caption">{label}</Text>
      <ScrollView
        horizontal
        showsHorizontalScrollIndicator={false}
        contentContainerStyle={{ gap: spacing[2] }}
        accessibilityRole="radiogroup"
        accessibilityLabel={label}
        {...(hint ? { accessibilityHint: hint } : {})}>
        {options.map((option) => {
          const on = option.value === value;
          return (
            <Pressable
              key={String(option.value)}
              accessibilityRole="radio"
              accessibilityLabel={option.label}
              accessibilityState={{ selected: on }}
              onPress={() => onChange(option.value)}
              style={{
                minHeight: minTouchTarget,
                minWidth: minTouchTarget,
                alignItems: 'center',
                justifyContent: 'center',
                paddingHorizontal: spacing[4],
                borderRadius: radii.full,
                backgroundColor: on ? colors.primary : colors.muted,
              }}>
              <Text dense variant="label" style={{ color: on ? colors.primaryForeground : colors.foreground }}>
                {option.label}
              </Text>
            </Pressable>
          );
        })}
      </ScrollView>
    </View>
  );
}
