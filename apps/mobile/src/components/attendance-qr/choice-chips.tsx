import { View } from 'react-native';

import { ChoiceChip, Text } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

export interface Choice<T extends string | number | null> {
  readonly value: T;
  readonly label: string;
}

/** A group of one-tap choices (one selected), wrapped over lines: a radio group with VoiceOver/TalkBack roles. */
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
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[2] }}>
      <Text variant="label">{label}</Text>
      <View
        accessibilityRole="radiogroup"
        accessibilityLabel={label}
        {...(hint ? { accessibilityHint: hint } : {})}
        style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
        {options.map((option) => (
          <ChoiceChip key={String(option.value)} selected={option.value === value} label={option.label} onPress={() => onChange(option.value)} />
        ))}
      </View>
      {hint ? <Text variant="caption">{hint}</Text> : null}
    </View>
  );
}
