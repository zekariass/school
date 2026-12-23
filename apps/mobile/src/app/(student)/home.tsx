import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { StudentScanEntry } from '@/components/attendance-qr/entries';
import { ClassCard } from '@/components/class-card';
import { PlaceholderScreen } from '@/components/placeholder-screen';
import { ProblemBanner } from '@/components/problem-banner';
import { PushPromptCard } from '@/components/push-prompt-card';
import { TabHeader } from '@/components/tab-header';
import { MyWorkEntry } from '@/components/assignments/entries';
import { LibraryEntry } from '@/components/library/entry';
import { MyProgressEntry } from '@/components/curriculum/entries';
import { MyResultsEntry } from '@/components/grading/entries';
import { MyExamsEntry } from '@/components/exams/entries';
import { MyQuizzesEntry } from '@/components/quizzes/entries';
import { MyLessonsEntry } from '@/components/timetable/entries';
import { EmptyState, ListGroup, Screen, SectionLabel } from '@/components/ui';
import { EntryCard, EntryDoors } from '@/components/grading/entry-card';
import { useMe } from '@/lib/auth/use-me';
import { teacherNames } from '@/lib/people/classes';
import { useClassTeachers, useMyClasses } from '@/lib/people/queries';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import type { components } from '@school/api-client';

type MyClass = components['schemas']['MyClass'];

/** The developer role preview has no account behind it, so it keeps the placeholder. */
export default function HomeTab() {
  const { preview } = useSession();
  return preview ? <PlaceholderScreen kind="studentHome" /> : <StudentHome />;
}

/** The student's home: their classes as big friendly cards. */
function StudentHome() {
  const t = useTranslations();
  const { spacing, colors } = useAppTheme();
  const me = useMe();
  const classes = useMyClasses();
  const queryClient = useQueryClient();
  const [refreshing, setRefreshing] = useState(false);

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([classes.refetch(), queryClient.invalidateQueries({ queryKey: ['classes', 'teachers'] })]);
    } finally {
      setRefreshing(false);
    }
  }

  const mine = (classes.data ?? []).filter((cls) => cls.role === 'STUDENT');
  const name = me.data?.givenName;

  return (
    <Screen
      scroll
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={refresh} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <TabHeader title={name ? t('mobile.student.greeting', { name }) : t('mobile.student.greetingNoName')} icon={{ ios: 'house.fill', android: 'home' }} />
      <PushPromptCard />
      <StudentScanEntry />
      <EntryDoors>
        <CalendarEntry />
        <PortfolioEntry />
        <LibraryEntry />
        <MyWorkEntry />
        <MyQuizzesEntry />
        <MyExamsEntry />
        <MyResultsEntry />
        <MyProgressEntry />
      </EntryDoors>
      <MyLessonsEntry />

      {classes.isPending ? (
        <View style={{ paddingVertical: spacing[8] }}>
          <ActivityIndicator color={colors.primary} />
        </View>
      ) : classes.isError && !classes.data ? (
        <ProblemBanner
          error={classes.error}
          fallbackTitle={t('mobile.student.errorTitle')}
          fallbackBody={t('mobile.student.errorBody')}
          onRetry={() => void classes.refetch()}
        />
      ) : mine.length === 0 ? (
        <EmptyState
          icon={{ ios: 'star.fill', android: 'star' }}
          title={t('mobile.student.emptyTitle')}
          body={t('mobile.student.emptyBody')}
        />
      ) : (
        <View style={{ gap: spacing[3] }}>
          <SectionLabel label={t('mobile.student.myClasses')} />
          <ListGroup>
            {mine.map((cls) => (
              <StudentClassCard key={cls.id} cls={cls} />
            ))}
          </ListGroup>
        </View>
      )}
    </Screen>
  );
}

function StudentClassCard({ cls }: { cls: MyClass }) {
  const t = useTranslations();
  const teachers = useClassTeachers(cls.schoolId, cls.id);
  const names = teachers.data ? teacherNames(teachers.data) : '';
  const lines = [names ? t('mobile.student.withTeachers', { names }) : null, cls.gradeLevelName, cls.schoolName];
  return (
    <ClassCard
      layout="row"
      cls={cls}
      lines={lines}
      accessibilityLabel={[cls.name, names ? t('mobile.student.withTeachers', { names }) : null].filter(Boolean).join(', ')}
    />
  );
}

/** A student has five tabs already (Android shows at most five), so the calendar is a door on the home screen. */
function CalendarEntry() {
  const t = useTranslations();
  return (
    <EntryCard
      title={t('mobile.calendar.entry.title')}
      body={t('mobile.calendar.entry.body')}
      icon={{ ios: 'calendar', android: 'calendar_month' }}
      href="/events"
    />
  );
}

/** The portfolio has no tab (five at most): a door on the home screen opens the student's own work. */
function PortfolioEntry() {
  const t = useTranslations();
  return (
    <EntryCard
      title={t('mobile.portfolio.entry.title')}
      body={t('mobile.portfolio.entry.body')}
      icon={{ ios: 'photo.on.rectangle.angled', android: 'photo_library' }}
      href="/portfolio/mine"
    />
  );
}
