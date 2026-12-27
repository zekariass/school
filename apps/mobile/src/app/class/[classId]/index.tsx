import { useQueryClient } from '@tanstack/react-query';
import { Stack, router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ClassAnnouncementButton } from '@/components/announcements/school-entry';
import { ClassQrButtons } from '@/components/attendance-qr/entries';
import { ActionTiles } from '@/components/action-tiles';
import { ClassBanner } from '@/components/class-banner';
import { useCanPrintCertificates } from '@/lib/certificates/queries';
import { useClassProgressTile } from '@/components/curriculum/entries';
import { ClassPortfolioButtons } from '@/components/portfolio/class-actions';
import { ProblemBanner } from '@/components/problem-banner';
import { RosterGrid } from '@/components/roster-grid';
import { OfflineNote } from '@/components/sync/offline-note';
import { QueueIndicator } from '@/components/sync/queue-indicator';
import { Button, ButtonRow, Card, EmptyState, ListGroup, Notice, Screen, SectionLabel, Text } from '@/components/ui';
import { canEditRoster, teacherNames } from '@/lib/people/classes';
import { useClassDetail, useClassTeachers, useMyClass, useRoster } from '@/lib/people/queries';
import { useAttentionOperations } from '@/lib/sync/runtime';
import { useAssignmentsAvailable } from '@/lib/assignments/queries';
import { useCanGradeClass } from '@/lib/grading/queries';
import { useTimetableCapabilities } from '@/lib/timetable/queries';
import { isRollOp } from '@/lib/sync/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** A class: its details, the roster as an avatar wall and the roster actions. */
export default function ClassDetail() {
  const t = useTranslations();
  const { spacing, colors } = useAppTheme();
  const { classId } = useLocalSearchParams<{ classId: string }>();
  const { cls, query: mine } = useMyClass(classId);
  const schoolId = cls?.schoolId;
  const detail = useClassDetail(schoolId, classId);
  const teachers = useClassTeachers(schoolId, classId);
  const roster = useRoster(schoolId, classId);
  const timetable = useTimetableCapabilities(schoolId);
  const assignmentsOn = useAssignmentsAvailable(schoolId && classId ? { schoolId, classId } : null);
  const marksOn = useCanGradeClass(schoolId && classId ? { schoolId, classId } : null);
  const progressOn = useClassProgressTile(cls);
  // The class's badge certificates: only when the API's own flag (`canPrintCertificates` of the class overview) says so.
  const certificatesOn = useCanPrintCertificates(cls?.schoolId, cls?.id);
  const queryClient = useQueryClient();
  const [refreshing, setRefreshing] = useState(false);
  const attentionCount = useAttentionOperations().filter((op) => isRollOp(op) && op.classId === classId).length;

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([
        mine.refetch(),
        detail.refetch(),
        teachers.refetch(),
        roster.refetch(),
        queryClient.invalidateQueries({ queryKey: ['student'] }),
      ]);
    } finally {
      setRefreshing(false);
    }
  }

  const editable = canEditRoster(cls);
  const students = roster.data ?? [];
  const info = detail.data;
  const grade = info?.gradeLevelName ?? cls?.gradeLevelName;
  const year = info?.academicYearName;
  const subtitle = [grade, year].filter(Boolean).join(' · ');
  const others = teachers.data ? teacherNames(teachers.data) : '';

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={refresh} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[5] }}>
      <Stack.Screen options={{ title: cls?.name ?? t('mobile.classes.classTitle') }} />

      {!cls && mine.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : !cls ? (
        <EmptyState
          icon={{ ios: 'questionmark.circle', android: 'help' }}
          title={t('mobile.classes.notFoundTitle')}
          body={t('mobile.classes.notFoundBody')}>
          <Button label={t('common.back')} onPress={() => router.back()} />
        </EmptyState>
      ) : (
        <>
          <ClassBanner
            cls={cls}
            lines={[
              subtitle,
              t('mobile.classes.studentCount', { count: roster.data?.length ?? cls.studentCount }),
              others ? t('mobile.classes.teachersLine', { names: others }) : null,
            ]}
          />

          {cls.status === 'ARCHIVED' ? <Notice tone="neutral">{t('mobile.classes.archivedNote')}</Notice> : null}

          {cls.role === 'TEACHER' && cls.status === 'ACTIVE' ? (
            <View style={{ gap: spacing[3] }}>
              <ActionTiles
                tiles={[
                  {
                    key: 'attendance',
                    label: t('mobile.attendance.open'),
                    icon: { ios: 'checklist', android: 'checklist' },
                    tone: 'success',
                    onPress: () => router.push({ pathname: '/class/[classId]/attendance', params: { classId: cls.id } }),
                  },
                  {
                    key: 'points',
                    label: t('mobile.points.openClass'),
                    icon: { ios: 'star.fill', android: 'star' },
                    tone: 'warning',
                    onPress: () => router.push({ pathname: '/class/[classId]/points', params: { classId: cls.id } }),
                  },
                  {
                    key: 'feed',
                    label: t('mobile.feed.openClassFeed'),
                    icon: { ios: 'photo.on.rectangle', android: 'photo_library' },
                    tone: 'primary',
                    onPress: () => router.push({ pathname: '/feed/class/[classId]', params: { classId: cls.id, schoolId: cls.schoolId } }),
                  },
                  {
                    key: 'absences',
                    label: t('mobile.absence.inbox.open'),
                    icon: { ios: 'person.fill.xmark', android: 'person_off' },
                    tone: 'destructive',
                    onPress: () => router.push({ pathname: '/class/[classId]/absences', params: { classId: cls.id } }),
                  },
                  // The class's assignments (read and review; setting new work stays on the web): only after the API answered the
                  // one-item read, so a school that has not turned them on shows no tile.
                  ...(assignmentsOn
                    ? [
                        {
                          key: 'assignments',
                          label: t('mobile.assignments.class.open'),
                          icon: { ios: 'checklist', android: 'assignment' } as const,
                          tone: 'info' as const,
                          onPress: () => router.push({ pathname: '/assignments/class/[classId]', params: { classId: cls.id, schoolId: cls.schoolId } }),
                        },
                      ]
                    : []),
                  // The class's marks: only after the API answered the assessment list for this person, so a school without
                  // grading, an assistant and a class the person does not grade show no tile.
                  ...(marksOn
                    ? [
                        {
                          key: 'marks',
                          label: t('mobile.grading.teacher.open'),
                          icon: { ios: 'graduationcap', android: 'school' } as const,
                          tone: 'success' as const,
                          onPress: () => router.push({ pathname: '/grading/class/[classId]', params: { classId: cls.id, schoolId: cls.schoolId } }),
                        },
                      ]
                    : []),
                  // The class's learning progress: only when the school's curriculum capabilities say it is on for this teacher.
                  ...(progressOn
                    ? [
                        {
                          key: 'progress',
                          label: t('mobile.curriculum.class.open'),
                          icon: { ios: 'chart.bar.fill', android: 'bar_chart' } as const,
                          tone: 'info' as const,
                          onPress: () => router.push({ pathname: '/progress/class/[classId]', params: { classId: cls.id } }),
                        },
                      ]
                    : []),
                  // The class's timetable: only when the school's capabilities say it is on (it ships off).
                  ...(timetable.data?.enabled === true
                    ? [
                        {
                          key: 'timetable',
                          label: t('mobile.timetable.classOpen'),
                          icon: { ios: 'calendar.badge.clock', android: 'calendar_clock' } as const,
                          tone: 'primary' as const,
                          onPress: () => router.push({ pathname: '/timetable/classes/[classId]', params: { classId: cls.id, schoolId: cls.schoolId } }),
                        },
                      ]
                    : []),
                  // The class's badge certificates (D75): only when the class overview's `canPrintCertificates` flag is true.
                  ...(certificatesOn
                    ? [
                        {
                          key: 'certificates',
                          label: t('mobile.certificates.class.open'),
                          icon: { ios: 'rosette', android: 'workspace_premium' } as const,
                          tone: 'warning' as const,
                          onPress: () => router.push({ pathname: '/class/[classId]/certificates', params: { classId: cls.id } }),
                        },
                      ]
                    : []),
                  {
                    key: 'toolkit',
                    label: t('mobile.toolkit.open'),
                    icon: { ios: 'timer', android: 'timer' },
                    tone: 'info',
                    onPress: () => router.push({ pathname: '/class/[classId]/toolkit', params: { classId: cls.id } }),
                  },
                ]}
              />
              <ListGroup>
                <ClassQrButtons asRows schoolId={cls.schoolId} classId={cls.id} />
                <ClassAnnouncementButton asRow schoolId={cls.schoolId} classId={cls.id} />
                <ClassPortfolioButtons asRows schoolId={cls.schoolId} classId={cls.id} />
              </ListGroup>
              <QueueIndicator classId={cls.id} />
              {attentionCount > 0 ? (
                <Button
                  variant="destructive"
                  label={t('mobile.attendance.issues.banner', { count: attentionCount })}
                  onPress={() => router.push({ pathname: '/class/[classId]/attendance-issues', params: { classId: cls.id } })}
                />
              ) : null}
            </View>
          ) : null}

          {editable ? (
            <ButtonRow gap={spacing[3]}>
              <Button
                variant="secondary"
                size="medium"
                label={t('mobile.classes.addStudents')}
                onPress={() => router.push({ pathname: '/class/[classId]/add-students', params: { classId: cls.id } })}
              />
              <Button
                variant="secondary"
                size="medium"
                label={t('mobile.classes.newStudent.action')}
                onPress={() => router.push({ pathname: '/class/[classId]/new-student', params: { classId: cls.id } })}
              />
            </ButtonRow>
          ) : null}

          <View style={{ gap: spacing[3] }}>
            <SectionLabel label={t('mobile.classes.rosterTitle')} />
            <OfflineNote fromCache={roster.fromCache} fetchedAt={roster.fetchedAt} />
            {roster.isPending ? (
              <ActivityIndicator color={colors.primary} />
            ) : roster.isError && !roster.data ? (
              <ProblemBanner
                error={roster.error}
                fallbackTitle={t('mobile.classes.rosterErrorTitle')}
                fallbackBody={t('mobile.classes.rosterErrorBody')}
                onRetry={() => void roster.refetch()}
              />
            ) : students.length === 0 ? (
              <EmptyState
                icon={{ ios: 'person.2.fill', android: 'groups' }}
                title={t('mobile.classes.rosterEmptyTitle')}
                body={t('mobile.classes.rosterEmptyBody')}
              />
            ) : (
              <RosterGrid
                students={students}
                onSelect={(student) =>
                  router.push({
                    pathname: '/class/[classId]/student/[studentId]',
                    params: { classId: cls.id, studentId: student.id },
                  })
                }
              />
            )}
          </View>

          <Card>
            <Text variant="callout" tone="muted">
              {t('mobile.classes.printHint')}
            </Text>
          </Card>
        </>
      )}
    </Screen>
  );
}
