import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { LEVEL_LABEL, STEP_COUNT, filledSteps, isMasteryLevel } from '@/lib/curriculum/model';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * Where a student stands on an objective: four steps, as many filled as the level reached, and always the level in words (the
 * steps are decoration, never the only signal). Colours come from the theme.
 */
export function LevelMeter({ level }: { level: string }) {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  const filled = filledSteps(level);
  const label = isMasteryLevel(level) ? t(LEVEL_LABEL[level]) : level;
  return (
    <View accessible accessibilityLabel={label} style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ flexDirection: 'row', gap: 3 }}>
        {Array.from({ length: STEP_COUNT }, (_, index) => (
          <View key={index} style={{ width: 24, height: 6, borderRadius: radii.full, backgroundColor: index < filled ? colors.primary : colors.muted }} />
        ))}
      </View>
      <Text variant="label" dense>
        {label}
      </Text>
    </View>
  );
}
