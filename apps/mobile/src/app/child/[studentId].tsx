import { useQueryClient } from '@tanstack/react-query';
import { Stack, router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Avatar } from '@/components/avatar';
import { ChildPointsView } from '@/components/points/child-points-view';
import { HomeAwardSheet } from '@/components/points/home-award-sheet';
import { ActionTiles } from '@/components/action-tiles';
import { ScreenBand } from '@/components/band';
import { ProblemBanner } from '@/components/problem-banner';
import { useChildHasAssignments } from '@/components/assignments/entries';
import { useChildHasProgress } from '@/components/curriculum/entries';
import { useChildHasFees } from '@/components/fees/entries';
import { useChildHasResults } from '@/components/grading/entries';
import { useChildExamTile } from '@/components/family-exams/entries';
import { useChildQuizTile } from '@/components/quizzes/entries';
import { useChildHasDocuments } from '@/components/reportcards/entries';
import { useChildHasTimetable } from '@/components/timetable/entries';
import { Button, Card, EmptyState, Notice, Screen, SectionLabel, Text } from '@/components/ui';
import { useMyChildren } from '@/lib/family/queries';
import { POINTS_ROOT } from '@/lib/points/keys';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * A guardian's view of one child's points: school points and home points as two separate blocks (never summed),
 * badges, and, when the link allows it, a button to give home points.
 */
export default function ChildPoints() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { studentId } = useLocalSearchParams<{ studentId: string }>();
  const children = useMyChildren();
  const queryClient = useQueryClient();
  const [refreshing, setRefreshing] = useState(false);
  const [sheetSchool, setSheetSchool] = useState<string | null>(null);
  const [given, setGiven] = useState<string | null>(null);

  const child = children.data?.children.find((candidate) => candidate.studentId === studentId);
  const hasTimetable = useChildHasTimetable(child);
  const hasAssignments = useChildHasAssignments(child);
  const hasResults = useChildHasResults(child);
  const hasFees = useChildHasFees(child);
  const hasDocuments = useChildHasDocuments(child);
  const hasProgress = useChildHasProgress(child);
  const quizTile = useChildQuizTile(child);
  const examTile = useChildExamTile(child);

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([children.refetch(), queryClient.invalidateQueries({ queryKey: [POINTS_ROOT] })]);
    } finally {
      setRefreshing(false);
    }
  }

  if (!child) {
    return (
      <Screen edges={['bottom']}>
        {children.isPending ? (
          <ActivityIndicator color={colors.primary} />
        ) : children.isError ? (
          <ProblemBanner
            error={children.error}
            fallbackTitle={t('mobile.points.child.errorTitle')}
            fallbackBody={t('mobile.points.child.errorBody')}
            onRetry={() => void children.refetch()}
          />
        ) : (
          <EmptyState
            icon={{ ios: 'person.crop.circle.badge.questionmark', android: 'help' }}
            title={t('mobile.points.child.notFoundTitle')}
            body={t('mobile.points.child.notFoundBody')}>
            <Button variant="secondary" label={t('common.back')} onPress={() => router.back()} />
          </EmptyState>
        )}
      </Screen>
    );
  }

  const canView = child.permissions.canViewAcademics;
  const canAward = child.permissions.canAwardPoints;
  const firstName = child.givenName;

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <Stack.Screen options={{ title: firstName, headerTitle: '' }} />
      <ScreenBand
        title={child.displayName}
        subtitle={child.schools.map((school) => school.schoolName).join(' · ') || null}
        leading={<Avatar mediaId={child.avatar?.id} name={child.displayName} seed={child.studentId} config={child.avatarConfig} size={56} />}
      />

      {given ? (
        <Notice tone="success" accessibilityRole="alert" accessibilityLiveRegion="polite">
          {given}
        </Notice>
      ) : null}

      <ActionTiles
        tiles={[
          ...(canView
            ? [
                {
                  key: 'portfolio',
                  label: t('mobile.portfolio.child.open', { name: firstName }),
                  icon: { ios: 'photo.on.rectangle.angled', android: 'photo_library' } as const,
                  tone: 'primary' as const,
                  onPress: () => router.push({ pathname: '/portfolio/child/[studentId]', params: { studentId: child.studentId } }),
                },
              ]
            : []),
          // The child's work: only when the link allows academics and a school of the child has assignments on (the API answered).
          ...(hasAssignments
            ? [
                {
                  key: 'assignments',
                  label: t('mobile.assignments.child.open', { name: firstName }),
                  icon: { ios: 'checklist', android: 'assignment' } as const,
                  tone: 'warning' as const,
                  onPress: () => router.push({ pathname: '/assignments/child/[studentId]', params: { studentId: child.studentId } }),
                },
              ]
            : []),
          // The child's fees: only when the link allows viewing fees and the API answered that the child has an invoice.
          ...(hasFees
            ? [
                {
                  key: 'fees',
                  label: t('mobile.fees.child.open', { name: firstName }),
                  icon: { ios: 'creditcard', android: 'payments' } as const,
                  tone: 'warning' as const,
                  onPress: () => router.push({ pathname: '/fees', params: { studentId: child.studentId } }),
                },
              ]
            : []),
          // The child's published results: only when the link allows academics and a school of the child has grading on.
          ...(hasResults
            ? [
                {
                  key: 'results',
                  label: t('mobile.grading.child.open', { name: firstName }),
                  icon: { ios: 'graduationcap', android: 'school' } as const,
                  tone: 'info' as const,
                  onPress: () => router.push({ pathname: '/grading/results', params: { studentId: child.studentId } }),
                },
              ]
            : []),
          ...(quizTile ? [quizTile] : []),
          // The child's online exams: only when the link allows academics and a school of the child has an exam to show.
          ...(examTile ? [examTile] : []),
          // The child's report cards and transcripts: only when the link allows academics and a school of the child answered the list.
          ...(hasDocuments
            ? [
                {
                  key: 'documents',
                  label: t('mobile.reportcards.child.open', { name: firstName }),
                  icon: { ios: 'doc.text', android: 'description' } as const,
                  tone: 'primary' as const,
                  onPress: () => router.push({ pathname: '/documents', params: { studentId: child.studentId } }),
                },
              ]
            : []),
          // The child's learning progress: only when the link allows academics and a school of the child answered a read of the levels.
          ...(hasProgress
            ? [
                {
                  key: 'progress',
                  label: t('mobile.curriculum.child.open', { name: firstName }),
                  icon: { ios: 'chart.bar.fill', android: 'bar_chart' } as const,
                  tone: 'success' as const,
                  onPress: () => router.push({ pathname: '/progress', params: { studentId: child.studentId } }),
                },
              ]
            : []),
          // The child's lessons: only when the link allows academics and a school of the child has the timetable on.
          ...(hasTimetable
            ? [
                {
                  key: 'timetable',
                  label: t('mobile.timetable.childOpen', { name: firstName }),
                  icon: { ios: 'calendar.badge.clock', android: 'calendar_clock' } as const,
                  tone: 'info' as const,
                  onPress: () => router.push({ pathname: '/timetable', params: { studentId: child.studentId } }),
                },
              ]
            : []),
          {
            key: 'attendance',
            label: t('mobile.attendance.guardian.open', { name: firstName }),
            icon: { ios: 'checklist', android: 'checklist' } as const,
            tone: 'success' as const,
            onPress: () => router.push({ pathname: '/child/[studentId]/attendance', params: { studentId: child.studentId } }),
          },
        ]}
      />

      {child.schools.map((school) => {
        const homeButton = canAward ? (
          <Button
            variant="secondary"
            label={t('mobile.points.home.open', { name: firstName })}
            onPress={() => {
              setGiven(null);
              setSheetSchool(school.schoolId);
            }}
          />
        ) : null;
        return (
          <View key={school.schoolId} style={{ gap: spacing[3] }}>
            {child.schools.length > 1 ? <SectionLabel label={school.schoolName} /> : null}
            {canView ? (
              <ChildPointsView
                schoolId={school.schoolId}
                studentId={child.studentId}
                schoolTitle={t('mobile.points.child.schoolPoints')}
                homeTitle={t('mobile.points.child.homePoints')}
                homeNote={t('mobile.points.child.homeNote')}
                homeAction={homeButton}
              />
            ) : (
              <Card>
                <Text>{t('mobile.points.child.noAccess')}</Text>
                {homeButton}
              </Card>
            )}
          </View>
        );
      })}

      {canAward && sheetSchool ? (
        <HomeAwardSheet
          visible
          schoolId={sheetSchool}
          studentId={child.studentId}
          childName={firstName}
          onClose={() => setSheetSchool(null)}
          onGiven={setGiven}
        />
      ) : null}
    </Screen>
  );
}
