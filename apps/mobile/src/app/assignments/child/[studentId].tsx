import { useQueryClient } from '@tanstack/react-query';
import { Stack, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { PendingBanner } from '@/components/assignments/pending-banner';
import { StudentWorkList } from '@/components/assignments/work-lists';
import { ScreenBand } from '@/components/band';
import { ProblemBanner } from '@/components/problem-banner';
import { EmptyState, Screen, Text } from '@/components/ui';
import { refreshAssignments } from '@/lib/assignments/queries';
import { useMyChildren } from '@/lib/family/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * A guardian's page for one child's work, one list per school of the child. Only when the link allows viewing academics (the API
 * decides again and answers 404 for a link that does not). A guardian may hand in for a young child from the assignment's page,
 * when the API allows it.
 */
export default function ChildAssignments() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { studentId } = useLocalSearchParams<{ studentId: string }>();
  const children = useMyChildren();
  const queryClient = useQueryClient();
  const [refreshing, setRefreshing] = useState(false);
  const child = children.data?.children.find((candidate) => candidate.studentId === studentId);

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([children.refetch(), refreshAssignments(queryClient)]);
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
      <Stack.Screen options={{ title: child ? t('mobile.assignments.child.titleFor', { name: child.givenName }) : t('mobile.assignments.child.title') }} />
      <ScreenBand
        title={child ? t('mobile.assignments.child.titleFor', { name: child.givenName }) : t('mobile.assignments.child.title')}
        subtitle={t('mobile.assignments.child.hint')}
        icon={{ ios: 'checklist', android: 'assignment' }}
      />
      <PendingBanner />
      {children.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : children.isError ? (
        <ProblemBanner error={children.error} fallbackTitle={t('mobile.assignments.loadFailedTitle')} fallbackBody={t('mobile.assignments.loadFailedBody')} onRetry={() => void children.refetch()} />
      ) : !child || !child.permissions.canViewAcademics ? (
        <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.assignments.child.noAccessTitle')} body={t('mobile.assignments.child.noAccessBody')} />
      ) : (
        child.schools.map((school) => (
          <View key={school.schoolId} style={{ gap: spacing[3] }}>
            {child.schools.length > 1 ? <Text variant="heading">{school.schoolName}</Text> : null}
            <StudentWorkList schoolId={school.schoolId} studentId={child.studentId} forGuardian />
          </View>
        ))
      )}
    </Screen>
  );
}
