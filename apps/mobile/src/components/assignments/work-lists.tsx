import { router } from 'expo-router';
import { useTranslations } from 'use-intl';
import { ActivityIndicator, View } from 'react-native';

import { GROUP_EMPTY, GROUP_LABEL } from '@/lib/assignments/labels';
import { WORK_GROUPS, inGroup, listState } from '@/lib/assignments/model';
import { useClassAssignments, useStudentWork } from '@/lib/assignments/queries';
import type { Assignment, AssignmentStatus } from '@/lib/assignments/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, EmptyState, SectionLabel, Text } from '../ui';

import { NeedsConnection } from './needs-connection';
import { WorkCard } from './work-card';

/** Opens one assignment. A guardian names the child whose work it is (ids only in the route). */
export function openAssignment(assignment: Pick<Assignment, 'id' | 'schoolId'>, studentId?: string) {
  router.push({ pathname: '/assignments/item/[assignmentId]', params: { assignmentId: assignment.id, schoolId: assignment.schoolId, ...(studentId ? { studentId } : {}) } });
}

/**
 * One student's work in one school, in three groups: to do, handed in (waiting for the teacher) and done. The groups only sort
 * what the API sent (each entry's latest attempt); nothing is filtered. Nothing is kept on the phone: offline, it says so.
 */
export function StudentWorkList({ schoolId, studentId, forGuardian }: { schoolId: string; studentId: string; forGuardian: boolean }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { query, entries } = useStudentWork(schoolId, studentId);
  const state = listState({ isPending: query.isPending, isError: query.isError, error: query.error, fetchStatus: query.fetchStatus, hasItems: entries.length > 0 });

  if (state === 'loading') return <ActivityIndicator />;
  if (state === 'offline') return <NeedsConnection onRetry={() => void query.refetch()} />;
  if (state === 'off') {
    return <EmptyState icon={{ ios: 'checklist', android: 'assignment' }} title={t('mobile.assignments.off.title')} body={t('mobile.assignments.off.body')} />;
  }
  if (state === 'error') {
    return <ProblemBanner error={query.error} fallbackTitle={t('mobile.assignments.loadFailedTitle')} fallbackBody={t('mobile.assignments.loadFailedBody')} onRetry={() => void query.refetch()} />;
  }
  if (state === 'empty') {
    return <EmptyState icon={{ ios: 'checklist', android: 'assignment' }} title={t('mobile.assignments.emptyTitle')} body={t('mobile.assignments.emptyBody')} />;
  }
  return (
    <View style={{ gap: spacing[5] }}>
      {WORK_GROUPS.map((group) => {
        const rows = inGroup(entries, group);
        return (
          <View key={group} style={{ gap: spacing[3] }}>
            <SectionLabel label={t(GROUP_LABEL[group])} />
            {rows.length === 0 ? <Text variant="caption">{t(GROUP_EMPTY[group])}</Text> : null}
            {rows.map((entry) => (
              <WorkCard
                key={entry.assignment.id}
                assignment={entry.assignment}
                latest={entry.latest}
                forStudentId={forGuardian ? studentId : undefined}
                studentId={studentId}
                onPress={() => openAssignment(entry.assignment, forGuardian ? studentId : undefined)}
              />
            ))}
          </View>
        );
      })}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.assignments.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
      {query.isError && !query.isFetchingNextPage ? <Button variant="ghost" label={t('common.retry')} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

/** A class's assignments as its teacher sees them (every status the API lets this person read, optionally one). */
export function ClassAssignmentsList({ schoolId, classId, status }: { schoolId: string; classId: string; status: AssignmentStatus | null }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { query, assignments } = useClassAssignments(schoolId, classId, status);
  const state = listState({ isPending: query.isPending, isError: query.isError, error: query.error, fetchStatus: query.fetchStatus, hasItems: assignments.length > 0 });

  if (state === 'loading') return <ActivityIndicator />;
  if (state === 'offline') return <NeedsConnection onRetry={() => void query.refetch()} />;
  if (state === 'off') {
    return <EmptyState icon={{ ios: 'checklist', android: 'assignment' }} title={t('mobile.assignments.off.title')} body={t('mobile.assignments.off.body')} />;
  }
  if (state === 'error') {
    return <ProblemBanner error={query.error} fallbackTitle={t('mobile.assignments.loadFailedTitle')} fallbackBody={t('mobile.assignments.loadFailedBody')} onRetry={() => void query.refetch()} />;
  }
  if (state === 'empty') {
    return <EmptyState icon={{ ios: 'checklist', android: 'assignment' }} title={t('mobile.assignments.class.emptyTitle')} body={t('mobile.assignments.class.emptyBody')} />;
  }
  return (
    <View style={{ gap: spacing[3] }}>
      {assignments.map((assignment) => (
        <WorkCard key={assignment.id} assignment={assignment} classMode onPress={() => openAssignment(assignment)} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.assignments.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}
