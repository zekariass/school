import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useCapabilitiesOf, useTimetableSchools } from '@/lib/timetable/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * "My lessons" for a teacher (Classes tab) or a student (home): a card that shows only when one of the person's schools has the
 * timetable switched on (the capabilities say so; it ships off). There is no timetable tab: each role already has its tabs.
 */
export function MyLessonsEntry() {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const { schools } = useTimetableSchools();
  if (schools.length === 0) return null;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t('mobile.timetable.entry.title')}
      accessibilityHint={t('mobile.timetable.entry.body')}
      onPress={() => router.push('/timetable')}
      style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget + 16, padding: spacing[4], borderRadius: radii['2xl'], backgroundColor: colors.accent }}>
      <SymbolView name={{ ios: 'calendar.badge.clock', android: 'calendar_clock', web: 'calendar_clock' } as SymbolViewProps['name']} size={32} tintColor={colors.accentForeground} />
      <View style={{ flex: 1 }}>
        <Text variant="heading" style={{ color: colors.accentForeground }}>
          {t('mobile.timetable.entry.title')}
        </Text>
        <Text variant="caption" style={{ color: colors.accentForeground }}>
          {t('mobile.timetable.entry.body')}
        </Text>
      </View>
      <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' } as SymbolViewProps['name']} size={18} tintColor={colors.accentForeground} />
    </Pressable>
  );
}

/**
 * Whether a guardian's child page offers the child's lessons: the link allows viewing academics and one of the child's schools has
 * the timetable on (both from the API; the lessons themselves are asked again with the child's id).
 */
export function useChildHasTimetable(child: { permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string; schoolName: string }[] } | undefined): boolean {
  const refs = child?.permissions.canViewAcademics ? child.schools.map((school) => ({ id: school.schoolId, name: school.schoolName })) : [];
  const { capabilities } = useCapabilitiesOf(refs);
  return refs.some((school) => capabilities.get(school.id)?.enabled === true);
}
