import { ScrollView } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { ChoiceChip } from '../ui';

export interface ToggleChip<T extends string> {
  value: T;
  label: string;
  icon?: { ios: string; android: string };
}

/**
 * A row of chips where each one switches on and off (the sources shown). A checked chip shows a tick as well as a fill, so the
 * state never rests on colour alone; at least one stays on (`minimum`).
 */
export function ToggleChips<T extends string>({
  chips,
  selected,
  onChange,
  accessibilityLabel,
  minimum = 1,
}: {
  chips: readonly ToggleChip<T>[];
  selected: readonly T[];
  onChange: (next: T[]) => void;
  accessibilityLabel: string;
  minimum?: number;
}) {
  const { spacing } = useAppTheme();
  return (
    <ScrollView horizontal showsHorizontalScrollIndicator={false} accessibilityLabel={accessibilityLabel} contentContainerStyle={{ gap: spacing[2], paddingVertical: 2 }}>
      {chips.map((chip) => {
        const on = selected.includes(chip.value);
        return (
          <ChoiceChip
            key={chip.value}
            role="checkbox"
            label={chip.label}
            selected={on}
            onPress={() => {
              const next = on ? selected.filter((value) => value !== chip.value) : [...selected, chip.value];
              if (next.length >= minimum) onChange(next);
            }}
          />
        );
      })}
    </ScrollView>
  );
}
