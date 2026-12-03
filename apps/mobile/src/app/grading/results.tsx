import { useQueryClient } from '@tanstack/react-query';
import { useLocalSearchParams } from 'expo-router';
import { useMemo, useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { Chips } from '@/components/feed/chips';
import { ResultsList } from '@/components/grading/results-list';
import { ProblemBanner } from '@/components/problem-banner';
import { EmptyState, Screen, Text } from '@/components/ui';
import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { useMyChildren } from '@/lib/family/queries';
import { chooseResultsChild } from '@/lib/grading/family';
import { refreshGrading } from '@/lib/grading/queries';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Published results: a student's own in each of their schools, or a guardian's view of one child (chips pick the child). The
 * route carries ids only: `studentId` (a guardian's child page) and `schoolId` (a notification).
 */
export default function Results() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { studentId, schoolId } = useLocalSearchParams<{ studentId?: string; schoolId?: string }>();
  const { activeRole } = useSession();
  const me = useMe();
  const refs = useMemo(() => studentRefs(me.data?.memberships), [me.data?.memberships]);
  const own = !studentId && activeRole !== 'guardian' && refs.length > 0;
  const children = useMyChildren(!!me.data && !own);
  const queryClient = useQueryClient();
  const [pickedSchool, setPickedSchool] = useState<string | null>(null);
  const [pickedChild, setPickedChild] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([refreshGrading(queryClient), own ? undefined : children.refetch()]);
    } finally {
      setRefreshing(false);
    }
  }

  const school = refs.find((ref) => ref.schoolId === (pickedSchool ?? schoolId)) ?? refs[0];
  const kids = (children.data?.children ?? []).filter((child) => child.permissions.canViewAcademics);
  const child = chooseResultsChild(kids, pickedChild ?? studentId, schoolId);

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <ScreenBand
        title={own ? t('family.grading.student.title') : t('family.grading.title')}
        subtitle={own ? t('family.grading.student.subtitle') : t('family.grading.subtitle')}
        icon={{ ios: 'graduationcap', android: 'school' }}
      />
      {me.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : own && school ? (
        <>
          {refs.length > 1 ? (
            <Chips accessibilityLabel={t('family.grading.student.school')} value={school.schoolId} onChange={setPickedSchool} chips={refs.map((ref) => ({ value: ref.schoolId, label: ref.schoolName }))} />
          ) : null}
          <ResultsList key={school.schoolId} schoolId={school.schoolId} studentId={undefined} />
        </>
      ) : children.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : children.isError ? (
        <ProblemBanner error={children.error} fallbackTitle={t('family.grading.loadFailed')} fallbackBody={t('mobile.grading.tryAgain')} onRetry={() => void children.refetch()} />
      ) : !child ? (
        <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('family.grading.title')} body={t('family.grading.noChildren')} />
      ) : (
        <>
          {kids.length > 1 ? (
            <Chips accessibilityLabel={t('family.grading.filter')} value={child.studentId} onChange={setPickedChild} chips={kids.map((kid) => ({ value: kid.studentId, label: kid.givenName || kid.displayName }))} />
          ) : (
            <Text variant="heading">{child.displayName}</Text>
          )}
          {child.schools.length === 0 ? <Text>{t('family.grading.noSchools')}</Text> : null}
          {child.schools.map((entry) => (
            <View key={`${child.studentId}-${entry.schoolId}`} style={{ gap: spacing[3] }}>
              {child.schools.length > 1 ? <Text variant="heading">{entry.schoolName}</Text> : null}
              <ResultsList schoolId={entry.schoolId} studentId={child.studentId} />
            </View>
          ))}
        </>
      )}
    </Screen>
  );
}
