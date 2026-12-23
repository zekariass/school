import { useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { SchoolAnnouncementsButton } from '@/components/announcements/school-entry';
import { StaffAttendanceButton } from '@/components/attendance/staff-entry';
import { TodaysLessons } from '@/components/attendance/todays-lessons';
import { StaffQrButtons } from '@/components/attendance-qr/entries';
import { ClassCard, ClassGrid } from '@/components/class-card';
import { LessonPlansEntry } from '@/components/lesson-plans/entry';
import { PlaceholderScreen } from '@/components/placeholder-screen';
import { ProblemBanner } from '@/components/problem-banner';
import { PushPromptCard } from '@/components/push-prompt-card';
import { OfflineNote } from '@/components/sync/offline-note';
import { TabHeader } from '@/components/tab-header';
import { MyLessonsEntry } from '@/components/timetable/entries';
import { TutorServicesEntry } from '@/components/tutor-services/entry';
import { EmptyState, ListGroup, ListRow, Screen, SectionLabel } from '@/components/ui';
import { useMyClasses } from '@/lib/people/queries';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** The developer role preview has no account behind it, so it keeps the placeholder. */
export default function ClassesTab() {
  const { preview } = useSession();
  return preview ? <PlaceholderScreen kind="teacherClasses" /> : <TeacherClasses />;
}

/** "My classes": the classes the signed-in teacher teaches, as cards. */
function TeacherClasses() {
  const t = useTranslations();
  const { spacing, colors } = useAppTheme();
  const classes = useMyClasses();
  const queryClient = useQueryClient();
  const [refreshing, setRefreshing] = useState(false);

  async function refresh() {
    setRefreshing(true);
    try {
      await classes.refetch();
      await queryClient.invalidateQueries({ queryKey: ['classes', 'roster'] });
    } finally {
      setRefreshing(false);
    }
  }

  const mine = (classes.data ?? []).filter((cls) => cls.role === 'TEACHER');
  const multiSchool = new Set(mine.map((cls) => cls.schoolId)).size > 1;
  const schools = [...new Map(mine.map((cls) => [cls.schoolId, { id: cls.schoolId, name: cls.schoolName ?? '' }])).values()];

  return (
    <Screen
      scroll
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={refresh} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <TabHeader title={t('mobile.classes.title')} icon={{ ios: 'books.vertical.fill', android: 'menu_book' }} />
      <OfflineNote fromCache={classes.fromCache} fetchedAt={classes.fetchedAt} />
      <PushPromptCard />
      <MyLessonsEntry />
      <TodaysLessons schoolIds={schools.map((school) => school.id)} />
      <LessonPlansEntry />
      <TutorServicesEntry />

      {classes.isPending ? (
        <View style={{ paddingVertical: spacing[8] }}>
          <ActivityIndicator color={colors.primary} />
        </View>
      ) : classes.isError && !classes.data ? (
        <ProblemBanner
          error={classes.error}
          fallbackTitle={t('mobile.classes.errorTitle')}
          fallbackBody={t('mobile.classes.errorBody')}
          onRetry={() => void classes.refetch()}
        />
      ) : mine.length === 0 ? (
        <EmptyState
          icon={{ ios: 'person.3.fill', android: 'groups' }}
          title={t('mobile.empty.teacherClasses.title')}
          body={t('mobile.empty.teacherClasses.body')}
        />
      ) : (
        <View style={{ gap: spacing[5] }}>
          <View style={{ gap: spacing[3] }}>
            <SectionLabel label={t('nav.classes')} />
            <ClassGrid>
              {mine.map((cls) => {
                const students = t('mobile.classes.studentCount', { count: cls.studentCount });
                const lines = [cls.gradeLevelName, students, multiSchool ? cls.schoolName : null];
                return (
                  <ClassCard
                    key={cls.id}
                    cls={cls}
                    lines={lines}
                    tag={cls.status === 'ARCHIVED' ? t('mobile.classes.archived') : undefined}
                    accessibilityLabel={[cls.name, cls.gradeLevelName, students].filter(Boolean).join(', ')}
                    onPress={() => router.push({ pathname: '/class/[classId]', params: { classId: cls.id } })}
                  />
                );
              })}
            </ClassGrid>
          </View>
          {schools.map((school) => (
            <ListGroup key={school.id}>
              <ListRow
                icon={{ ios: 'newspaper.fill', android: 'newspaper', web: 'newspaper' }}
                title={multiSchool ? t('mobile.feed.schoolNewsNamed', { school: school.name }) : t('mobile.feed.schoolNews')}
                onPress={() => router.push({ pathname: '/feed/school/[schoolId]', params: { schoolId: school.id } })}
              />
              <SchoolAnnouncementsButton asRow schoolId={school.id} schoolName={multiSchool ? school.name : undefined} />
            </ListGroup>
          ))}
        </View>
      )}
      {/* Only for a teacher who is also a staff-attendance manager or reader (from /me): never for teachers as such. The QR check-in of staff:
          scanning the staff code, and for managers showing it and scanning staff cards (each follows /me and the school's methods). */}
      <ListGroup label={t('mobile.attendance.staff.entry')}>
        <StaffAttendanceButton asRow />
        <StaffQrButtons asRows />
      </ListGroup>
    </Screen>
  );
}
