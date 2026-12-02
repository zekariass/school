import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useMemo } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { studentRefs } from '@/lib/assignments/model';
import { useAnyAssignmentsAvailable } from '@/lib/assignments/queries';
import { useMe } from '@/lib/auth/use-me';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * "My work" on a student's home screen (there is no assignments tab: five tabs at most). The card shows only after the API
 * answered for one of the student's schools, so a school that has not turned assignments on shows nothing.
 */
export function MyWorkEntry() {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const me = useMe();
  const refs = useMemo(() => studentRefs(me.data?.memberships), [me.data?.memberships]);
  const available = useAnyAssignmentsAvailable(refs);
  if (!available) return null;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t('mobile.assignments.entry.title')}
      accessibilityHint={t('mobile.assignments.entry.body')}
      onPress={() => router.push('/assignments/mine')}
      style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget + 16, padding: spacing[4], borderRadius: radii['2xl'], backgroundColor: colors.accent }}>
      <SymbolView name={{ ios: 'checklist', android: 'assignment', web: 'assignment' } as SymbolViewProps['name']} size={32} tintColor={colors.accentForeground} />
      <View style={{ flex: 1 }}>
        <Text variant="heading" style={{ color: colors.accentForeground }}>
          {t('mobile.assignments.entry.title')}
        </Text>
        <Text variant="caption" style={{ color: colors.accentForeground }}>
          {t('mobile.assignments.entry.body')}
        </Text>
      </View>
      <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' } as SymbolViewProps['name']} size={18} tintColor={colors.accentForeground} />
    </Pressable>
  );
}

/**
 * Whether a guardian's child page offers the child's work: the link allows viewing academics and one of the child's schools has
 * assignments on (the API answered the one-item read).
 */
export function useChildHasAssignments(child: { studentId: string; permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string }[] } | undefined): boolean {
  const targets = child?.permissions.canViewAcademics ? child.schools.map((school) => ({ schoolId: school.schoolId, studentId: child.studentId })) : [];
  return useAnyAssignmentsAvailable(targets);
}
