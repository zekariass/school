import { useQueryClient } from '@tanstack/react-query';
import { useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { ChildExamList } from '@/components/family-exams/child-exam-list';
import { ProblemBanner } from '@/components/problem-banner';
import { EmptyState, Screen, Text } from '@/components/ui';
import { EXAMS_ROOT } from '@/lib/exams/keys';
import { useMyChildren } from '@/lib/family/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

const ICON = { ios: 'doc.text', android: 'assignment' } as const;

/** A guardian's view of one child's online exams, per school. The route carries the child's id only. */
export default function ChildExams() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { studentId } = useLocalSearchParams<{ studentId: string }>();
  const children = useMyChildren();
  const queryClient = useQueryClient();
  const [refreshing, setRefreshing] = useState(false);
  const child = children.data?.children.find((candidate) => candidate.studentId === studentId && candidate.permissions.canViewAcademics);

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([children.refetch(), queryClient.invalidateQueries({ queryKey: [EXAMS_ROOT] })]);
    } finally {
      setRefreshing(false);
    }
  }

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <ScreenBand title={t('mobile.familyExams.title')} subtitle={child?.displayName ?? null} icon={ICON} />
      {children.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : children.isError && !child ? (
        <ProblemBanner error={children.error} fallbackTitle={t('mobile.familyExams.loadFailed')} fallbackBody={t('mobile.familyExams.tryAgain')} onRetry={() => void children.refetch()} />
      ) : !child ? (
        <EmptyState icon={ICON} title={t('mobile.familyExams.gone.title')} body={t('mobile.familyExams.gone.body')} />
      ) : (
        child.schools
          .filter((school) => school.status !== 'TRANSFERRED')
          .map((school) => (
            <View key={school.schoolId} style={{ gap: spacing[3] }}>
              {child.schools.length > 1 ? <Text variant="heading">{school.schoolName}</Text> : null}
              <ChildExamList schoolId={school.schoolId} studentId={child.studentId} />
            </View>
          ))
      )}
    </Screen>
  );
}
