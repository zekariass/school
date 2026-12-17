import { useQueryClient } from '@tanstack/react-query';
import { Stack, router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl, ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { AssignmentInfo } from '@/components/assignments/assignment-info';
import { AttemptsSection } from '@/components/assignments/attempts-section';
import { HandInSection } from '@/components/assignments/handin-section';
import { MyGroupCard } from '@/components/assignments/my-group-card';
import { NeedsConnection } from '@/components/assignments/needs-connection';
import { RosterSection } from '@/components/assignments/roster-section';
import { Chips } from '@/components/feed/chips';
import { ProblemBanner } from '@/components/problem-banner';
import { Button, EmptyState, Text } from '@/components/ui';
import { ApiRequestError } from '@/lib/api-error';
import { shownDeadline } from '@/lib/assignments/deadline';
import { groupOf } from '@/lib/assignments/groups';
import { isFeatureOff, needsConnection, viewerOf } from '@/lib/assignments/model';
import { refreshAssignments, useAssignmentAnywhere, useAssignmentQuery, useAttempts, useGroups } from '@/lib/assignments/queries';
import type { Assignment } from '@/lib/assignments/types';
import { useMe } from '@/lib/auth/use-me';
import { useMyChildren } from '@/lib/family/queries';
import { shouldLookUpSchools } from '@/lib/feed/notification-school';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { SCREEN_INSET } from '@/lib/theme/layout';

/**
 * One assignment. Opened from a list or from a notification (`/assignments/{id}`: the school comes with the notification, and
 * without it the caller's schools are asked in turn). What the page offers comes from the API: the assignment's own `capabilities`
 * and `acceptingSubmissions`, and each attempt's flags. A teacher who reviews sees the roster; a student or a guardian sees the
 * child's attempts and the hand-in.
 */
export default function AssignmentScreen() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { assignmentId, schoolId: schoolParam, studentId: studentParam } = useLocalSearchParams<{ assignmentId: string; schoolId?: string; studentId?: string }>();
  const direct = useAssignmentQuery(schoolParam, assignmentId);
  const lookup = shouldLookUpSchools(schoolParam, direct.error);
  const anywhere = useAssignmentAnywhere(assignmentId, undefined, lookup);
  const assignment = direct.data ?? anywhere.data?.value;

  if (!assignment) {
    const pending = lookup ? anywhere.isPending || anywhere.fetchStatus === 'idle' : direct.isPending;
    const paused = lookup ? anywhere.fetchStatus === 'paused' : direct.fetchStatus === 'paused';
    const failure = lookup ? anywhere.error : direct.error;
    const missing = failure instanceof ApiRequestError && (failure.status === 404 || failure.status === 403);
    const retry = () => void (lookup ? anywhere.refetch() : direct.refetch());
    return (
      <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background, padding: spacing[5], paddingHorizontal: SCREEN_INSET, justifyContent: 'center' }}>
        <Stack.Screen options={{ title: t('mobile.assignments.item.title') }} />
        {paused || needsConnection(failure) ? (
          <NeedsConnection onRetry={retry} />
        ) : pending && !failure ? (
          <ActivityIndicator color={colors.primary} />
        ) : failure && !missing ? (
          <ProblemBanner error={failure} fallbackTitle={t('mobile.assignments.loadFailedTitle')} fallbackBody={t('mobile.assignments.loadFailedBody')} onRetry={retry} />
        ) : (
          <EmptyState
            icon={{ ios: 'questionmark.folder', android: 'folder_off' }}
            title={t('mobile.assignments.item.notFoundTitle')}
            body={isFeatureOff(failure) ? t('mobile.assignments.off.body') : t('mobile.assignments.item.notFoundBody')}>
            <Button label={t('common.back')} onPress={() => (router.canGoBack() ? router.back() : router.replace('/'))} />
          </EmptyState>
        )}
      </SafeAreaView>
    );
  }
  return <AssignmentView assignment={assignment} studentParam={studentParam} />;
}

function AssignmentView({ assignment, studentParam }: { assignment: Assignment; studentParam: string | undefined }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const me = useMe();
  const { activeRole } = useSession();
  const children = useMyChildren(activeRole === 'guardian');
  const [refreshing, setRefreshing] = useState(false);
  const [picked, setPicked] = useState<string | null>(null);
  const viewer = viewerOf(assignment, me.data?.memberships, children.data?.children);

  const guardianChildren = viewer.kind === 'guardian' ? viewer.children : [];
  const child = guardianChildren.find((candidate) => candidate.studentId === (picked ?? studentParam)) ?? guardianChildren[0];
  const attemptsFor = viewer.kind === 'student' ? viewer.studentId : child?.studentId;
  const attempts = useAttempts(assignment.schoolId, assignment.id, attemptsFor);
  const groups = useGroups(assignment.schoolId, assignment.id, !!assignment.groupWork && !!attemptsFor);
  const group = groupOf(groups.data, attemptsFor);

  async function refresh() {
    setRefreshing(true);
    try {
      await refreshAssignments(queryClient);
    } finally {
      setRefreshing(false);
    }
  }

  return (
    <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background }}>
      <Stack.Screen options={{ title: t('mobile.assignments.item.title') }} />
      <ScrollView
        contentContainerStyle={{ padding: spacing[5], paddingHorizontal: SCREEN_INSET, gap: spacing[4] }}
        keyboardShouldPersistTaps="handled"
        refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}>
        <AssignmentInfo
          assignment={assignment}
          deadline={shownDeadline(assignment, { teacher: viewer.kind === 'teacher', studentId: attemptsFor })}
          showStatus={viewer.kind === 'teacher' || viewer.kind === 'reader'}
        />

        {viewer.kind === 'teacher' ? <RosterSection assignment={assignment} /> : null}

        {viewer.kind === 'guardian' && guardianChildren.length > 1 ? (
          <Chips
            accessibilityLabel={t('mobile.assignments.item.child')}
            value={child?.studentId ?? ''}
            onChange={setPicked}
            chips={guardianChildren.map((candidate) => ({ value: candidate.studentId, label: candidate.name }))}
          />
        ) : null}

        {attemptsFor && assignment.groupWork && groups.isSuccess ? <MyGroupCard group={group} guardian={viewer.kind === 'guardian'} /> : null}

        {attemptsFor ? (
          attempts.isPending ? (
            attempts.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void attempts.refetch()} /> : <ActivityIndicator color={colors.primary} />
          ) : attempts.isError ? (
            needsConnection(attempts.error) ? (
              <NeedsConnection onRetry={() => void attempts.refetch()} />
            ) : (
              <ProblemBanner error={attempts.error} fallbackTitle={t('mobile.assignments.loadFailedTitle')} fallbackBody={t('mobile.assignments.loadFailedBody')} onRetry={() => void attempts.refetch()} />
            )
          ) : (
            <View style={{ gap: spacing[4] }}>
              {viewer.kind === 'guardian' && child ? <Text variant="caption">{t('mobile.assignments.item.forChild', { name: child.name })}</Text> : null}
              <HandInSection
                key={attemptsFor}
                assignment={assignment}
                attempts={attempts.data}
                forStudentId={viewer.kind === 'guardian' ? attemptsFor : undefined}
                groupId={group?.id}
                onRefresh={() => void attempts.refetch()}
              />
              <AttemptsSection attempts={attempts.data} schoolId={assignment.schoolId} title={assignment.title} />
            </View>
          )
        ) : null}
      </ScrollView>
    </SafeAreaView>
  );
}
