import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { ChoiceChip, SectionLabel } from '../ui';

/**
 * "All children" and one chip per child whose fees this adult may see: a choice of which child to look at (nothing is computed
 * from it; the API filters the invoices and receipts by the child's id). Under a section label; the chips wrap on a narrow phone.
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
  const { spacing } = useAppTheme();
  if (kids.length < 2) return null;
  return (
    <View style={{ gap: spacing[3] }}>
      <SectionLabel label={t('family.fees.filter')} />
      <View accessibilityRole="radiogroup" accessibilityLabel={t('family.fees.filter')} style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
        <ChoiceChip label={t('family.fees.allChildren')} selected={selected === null} onPress={() => onSelect(null)} />
        {kids.map((child) => (
          <ChoiceChip key={child.studentId} label={child.name} selected={selected === child.studentId} onPress={() => onSelect(child.studentId)} />
        ))}
      </View>
    </View>
  );
}
