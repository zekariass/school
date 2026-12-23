import { ScrollView } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { ChoiceChip } from '../ui';

export interface Chip<T extends string> {
  value: T;
  label: string;
}

/** A row of single-choice `ChoiceChip`s that scrolls sideways (a filter: all children, one child; all posts, drafts...). */
export function Chips<T extends string>({
  chips,
  value,
  onChange,
  accessibilityLabel,
}: {
  chips: readonly Chip<T>[];
  value: T;
  onChange: (value: T) => void;
  accessibilityLabel: string;
}) {
  const { spacing } = useAppTheme();
  return (
    <ScrollView
      horizontal
      showsHorizontalScrollIndicator={false}
      accessibilityRole="radiogroup"
      accessibilityLabel={accessibilityLabel}
      contentContainerStyle={{ gap: spacing[2], paddingVertical: 2 }}>
      {chips.map((chip) => (
        <ChoiceChip key={chip.value} label={chip.label} selected={chip.value === value} onPress={() => onChange(chip.value)} />
      ))}
    </ScrollView>
  );
}
