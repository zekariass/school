import { useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { Chips } from '@/components/feed/chips';
import { ProblemBanner } from '@/components/problem-banner';
import { EmptyState, Screen } from '@/components/ui';
import { useClock } from '@/lib/feed/use-clock';
import { useMyWeek, useTimetableSchools } from '@/lib/timetable/queries';
import { chooseChild, chooseSchool, childrenAt } from '@/lib/timetable/schools';
import { isCivilDate, localDateIn, shiftWeek } from '@/lib/timetable/week';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { WeekNav, WeekView } from './week-view';

export interface MyLessonsParams {
  /** A school-local date from a link or a notification (anything that is not a plain date is ignored). */
  date?: string | undefined;
  schoolId?: string | undefined;
  studentId?: string | undefined;
}

/**
 * "My lessons": the week of the person's own lessons (a teacher's teaching and substitutions, a student's classes, and for a
 * guardian one child's classes). Offered only for schools whose capabilities say the timetable is on; the week is read from the
 * API for the school's own dates and kept in memory only.
 */
export function MyLessonsScreen({ date, schoolId, studentId }: MyLessonsParams) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const now = useClock(60_000);
  const { schools, children, guardian, pending } = useTimetableSchools();
  const [pickedSchool, setPickedSchool] = useState<string | null>(schoolId ?? null);
  const [pickedChild, setPickedChild] = useState<string | null>(studentId ?? null);
  const [pickedDate, setPickedDate] = useState<string | null>(typeof date === 'string' && isCivilDate(date) ? date : null);
  const [refreshing, setRefreshing] = useState(false);

  const school = chooseSchool(schools, pickedSchool);
  const kids = guardian && school ? childrenAt(children, school.id) : [];
  const child = guardian ? chooseChild(kids, pickedChild) : null;
  // "Today" and the dates of the week are the school's, never the phone's.
  const today = localDateIn(school?.timeZone ?? 'UTC', now);
  const anchor = pickedDate ?? today;
  const ready = !!school && (!guardian || !!child);
  const week = useMyWeek(school?.id, child?.studentId ?? null, anchor, ready);

  async function refresh() {
    setRefreshing(true);
    try {
      await week.refetch();
    } finally {
      setRefreshing(false);
    }
  }

  const title = guardian && child ? t('mobile.timetable.childOpen', { name: child.name }) : t('mobile.timetable.title');

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <ScreenBand title={title} subtitle={schools.length > 1 && school ? school.name : null} icon={{ ios: 'calendar.badge.clock', android: 'calendar_clock' }} />

      {pending && schools.length === 0 ? (
        <View style={{ paddingVertical: spacing[8] }}>
          <ActivityIndicator color={colors.primary} />
        </View>
      ) : !ready || !school ? (
        <EmptyState icon={{ ios: 'calendar.badge.exclamationmark', android: 'event_busy' }} title={t('mobile.timetable.unavailable.title')} body={t('mobile.timetable.unavailable.body')} />
      ) : (
        <>
          {schools.length > 1 ? (
            <Chips
              accessibilityLabel={t('mobile.timetable.school.label')}
              chips={schools.map((option) => ({ value: option.id, label: option.name }))}
              value={school.id}
              onChange={(value) => {
                setPickedSchool(value);
                setPickedChild(null);
              }}
            />
          ) : null}
          {guardian && kids.length > 1 ? (
            <Chips
              accessibilityLabel={t('mobile.timetable.child.label')}
              chips={kids.map((option) => ({ value: option.studentId, label: option.name }))}
              value={child?.studentId ?? ''}
              onChange={setPickedChild}
            />
          ) : null}
          <WeekNav anchor={anchor} today={today} onShift={(weeks) => setPickedDate(shiftWeek(anchor, weeks))} onToday={() => setPickedDate(null)} />
          {week.isPending && !week.data ? (
            <View style={{ paddingVertical: spacing[6] }}>
              <ActivityIndicator color={colors.primary} />
            </View>
          ) : week.isError && !week.data ? (
            <ProblemBanner
              error={week.error}
              fallbackTitle={t('mobile.timetable.loadFailed.title')}
              fallbackBody={t('mobile.timetable.loadFailed.body')}
              onRetry={() => void week.refetch()}
            />
          ) : week.data ? (
            <WeekView
              week={week.data}
              anchor={anchor}
              today={today}
              displayZone={school.timeZone}
              showClass
              emptyTitle={guardian ? t('mobile.timetable.empty.titleChild') : t('mobile.timetable.empty.title')}
            />
          ) : null}
        </>
      )}
    </Screen>
  );
}
