import { Pressable, ScrollView } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * "All children" and one chip per child whose fees this adult may see: a choice of which child to look at (nothing is computed
 * from it; the API filters the invoices and receipts by the child's id). One row that scrolls on a narrow phone.
 */
export function ChildChips({
  kids,
  selected,
  onSelect,
}: {
  kids: readonly { studentId: string; name: string }[];
  selected: string | null;
  onSelect: (studentId: string | null) => void;
}) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  if (kids.length < 2) return null;
  const chip = (key: string, label: string, active: boolean, onPress: () => void) => (
    <Pressable
      key={key}
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ selected: active }}
      onPress={onPress}
      style={{
        minHeight: minTouchTarget,
        justifyContent: 'center',
        paddingHorizontal: spacing[4],
        borderRadius: radii.full,
        borderWidth: 1,
        borderColor: active ? colors.primary : colors.border,
        backgroundColor: active ? colors.primary : colors.card,
      }}>
      <Text variant="label" style={{ color: active ? colors.primaryForeground : colors.foreground }}>
        {label}
      </Text>
    </Pressable>
  );
  return (
    <ScrollView horizontal showsHorizontalScrollIndicator={false} accessibilityLabel={t('family.fees.filter')} contentContainerStyle={{ gap: spacing[2] }}>
      {chip('all', t('family.fees.allChildren'), selected === null, () => onSelect(null))}
      {kids.map((child) => chip(child.studentId, child.name, selected === child.studentId, () => onSelect(child.studentId)))}
    </ScrollView>
  );
}
