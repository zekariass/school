import type { ReactNode } from 'react';
import { SymbolView } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/** An active filter as a chip that removes itself (and asks again). Shared by the search of tutors and of group classes. */
export function RemovableChip({ label, onRemove }: { label: string; onRemove: () => void }) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t('mobile.tutoring.filters.remove', { name: label })}
      onPress={onRemove}
      style={{ minHeight: minTouchTarget, flexDirection: 'row', alignItems: 'center', gap: spacing[2], paddingHorizontal: spacing[3], borderRadius: radii.full, backgroundColor: colors.accent }}>
      <Text dense variant="label" style={{ color: colors.accentForeground }}>
        {label}
      </Text>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <SymbolView name={{ ios: 'xmark', android: 'close', web: 'close' }} size={12} tintColor={colors.accentForeground} />
      </View>
    </Pressable>
  );
}

/** The row of active-filter chips: a labelled group that wraps. */
export function ActiveFilters({ label, children }: { label: string; children: ReactNode }) {
  const { spacing } = useAppTheme();
  return (
    <View accessibilityLabel={label} style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
      {children}
    </View>
  );
}
