import { View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './text';

export interface SectionLabelProps {
  label: string;
  /** Something at the end of the line (a count, a "see all" link). */
  trailing?: React.ReactNode;
}

/** The label of a section: an uppercase overline followed by a hairline rule (the design's section header). */
export function SectionLabel({ label, trailing }: SectionLabelProps) {
  const { colors, spacing } = useAppTheme();
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
      <Text variant="overline" accessibilityRole="header" style={{ flexShrink: 1 }}>
        {label}
      </Text>
      <View
        accessibilityElementsHidden
        importantForAccessibility="no-hide-descendants"
        style={{ flex: 1, height: 1, backgroundColor: colors.border }}
      />
      {trailing}
    </View>
  );
}
