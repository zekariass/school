import { useLocalSearchParams } from 'expo-router';
import { useMemo, useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { StudentProgress } from '@/components/curriculum/progress-view';
import { Chips } from '@/components/feed/chips';
import { ProblemBanner } from '@/components/problem-banner';
import { EmptyState, Screen, Text } from '@/components/ui';
import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { chooseChild } from '@/lib/curriculum/model';
import { useRefreshCurriculum } from '@/lib/curriculum/queries';
import { useMyChildren } from '@/lib/family/queries';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

const ICON = { ios: 'chart.bar.fill', android: 'bar_chart' } as const;

/**
 * Learning progress: a student's own levels in each of their schools, or a guardian's view of one child (chips pick the child).
 * The route carries ids only: `studentId` (a guardian's child page). What is shown is exactly what the API answers for this
 * reader; the teacher's note is never part of it.
 */
export default function Progress() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { studentId } = useLocalSearchParams<{ studentId?: string }>();
  const { activeRole } = useSession();
  const me = useMe();
  const refs = useMemo(() => studentRefs(me.data?.memberships), [me.data?.memberships]);
  const own = !studentId && activeRole !== 'guardian' && refs.length > 0;
  const children = useMyChildren(!!me.data && !own);
  const refreshCurriculum = useRefreshCurriculum();
  const [pickedSchool, setPickedSchool] = useState<string | null>(null);
  const [pickedChild, setPickedChild] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([refreshCurriculum(), own ? undefined : children.refetch()]);
    } finally {
      setRefreshing(false);
    }
  }

  const school = refs.find((ref) => ref.schoolId === pickedSchool) ?? refs[0];
  const kids = (children.data?.children ?? []).filter((child) => child.permissions.canViewAcademics);
  const child = chooseChild(kids, pickedChild ?? studentId);

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <ScreenBand title={t('mobile.curriculum.title')} subtitle={t('mobile.curriculum.subtitle')} icon={ICON} />
      {me.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : own && school ? (
        <>
          {refs.length > 1 ? (
            <Chips accessibilityLabel={t('mobile.curriculum.school.pick')} value={school.schoolId} onChange={setPickedSchool} chips={refs.map((ref) => ({ value: ref.schoolId, label: ref.schoolName }))} />
          ) : null}
          <StudentProgress key={school.schoolId} schoolId={school.schoolId} studentId={school.studentId} />
        </>
      ) : children.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : children.isError ? (
        <ProblemBanner error={children.error} fallbackTitle={t('mobile.curriculum.child.loadFailed')} fallbackBody={t('mobile.curriculum.tryAgain')} onRetry={() => void children.refetch()} />
      ) : !child ? (
        <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.curriculum.title')} body={t('mobile.curriculum.child.none')} />
      ) : (
        <>
          {kids.length > 1 ? (
            <Chips accessibilityLabel={t('mobile.curriculum.child.pick')} value={child.studentId} onChange={setPickedChild} chips={kids.map((kid) => ({ value: kid.studentId, label: kid.givenName || kid.displayName }))} />
          ) : (
            <Text variant="heading">{child.displayName}</Text>
          )}
          {child.schools.length === 0 ? <Text>{t('mobile.curriculum.child.noSchools')}</Text> : null}
          {child.schools.map((entry) => (
            <View key={`${child.studentId}-${entry.schoolId}`} style={{ gap: spacing[3] }}>
              {child.schools.length > 1 ? <Text variant="heading">{entry.schoolName}</Text> : null}
              <StudentProgress schoolId={entry.schoolId} studentId={child.studentId} />
            </View>
          ))}
        </>
      )}
    </Screen>
  );
}
