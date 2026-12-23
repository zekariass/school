import type { ReactNode } from 'react';
import { SymbolView } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/** An active filter as a chip that removes itself (and asks again). Shared by the search of tutors and of group classes. */
export function RemovableChip({ label, onRemove }: { label: string; onRemove: () => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, controlHeights, minTouchTarget, spacing } = useAppTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t('mobile.tutoring.filters.remove', { name: label })}
      onPress={onRemove}
      hitSlop={Math.max(0, Math.ceil((minTouchTarget - controlHeights.dense) / 2))}
      style={{ minHeight: controlHeights.dense, flexDirection: 'row', alignItems: 'center', gap: spacing[2], paddingHorizontal: spacing[3], borderRadius: radiusRoles.control, borderWidth: 1.5, borderColor: colors.primary, backgroundColor: colors.primarySoft }}>
      <Text dense variant="label" style={{ color: colors.brand }}>
        {label}
      </Text>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <SymbolView name={{ ios: 'xmark', android: 'close', web: 'close' }} size={12} tintColor={colors.brand} />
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
