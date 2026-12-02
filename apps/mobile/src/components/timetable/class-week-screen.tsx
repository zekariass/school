import { useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { ProblemBanner } from '@/components/problem-banner';
import { EmptyState, Screen } from '@/components/ui';
import { useMyChildren } from '@/lib/family/queries';
import { useClock } from '@/lib/feed/use-clock';
import { useMyClasses } from '@/lib/people/queries';
import { useSession } from '@/lib/session/session-provider';
import { useClassWeek, useTimetableCapabilities } from '@/lib/timetable/queries';
import { schoolOfClass, toChildRefs } from '@/lib/timetable/schools';
import { isCivilDate, localDateIn, shiftWeek } from '@/lib/timetable/week';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { WeekNav, WeekView } from './week-view';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface ClassWeekParams {
  classId: string | undefined;
  schoolId?: string | undefined;
  date?: string | undefined;
}

/**
 * One class's week (Monday to Sunday). A teacher opens it from the class page, a guardian from a "lesson changed" notification.
 * The school comes from the link when it names one (and is an id), else from the person's own classes or their children's.
 */
export function ClassWeekScreen({ classId, schoolId, date }: ClassWeekParams) {
  if (!classId || !UUID.test(classId)) return <NotFound />;
  return schoolId && UUID.test(schoolId) ? (
    <ClassWeekFor classId={classId} schoolId={schoolId} date={date} />
  ) : (
    <ResolveSchool classId={classId} date={date} />
  );
}

function ResolveSchool({ classId, date }: { classId: string; date: string | undefined }) {
  const { colors, spacing } = useAppTheme();
  const { activeRole } = useSession();
  const classes = useMyClasses();
  const family = useMyChildren(activeRole === 'guardian');
  const resolved = schoolOfClass(classId, classes.data ?? [], toChildRefs(family.data?.children ?? []));
  if (resolved) return <ClassWeekFor classId={classId} schoolId={resolved} date={date} />;
  if (classes.isPending || (activeRole === 'guardian' && family.isPending)) {
    return (
      <Screen edges={['bottom']}>
        <View style={{ paddingVertical: spacing[8] }}>
          <ActivityIndicator color={colors.primary} />
        </View>
      </Screen>
    );
  }
  return <NotFound />;
}

function NotFound() {
  const t = useTranslations();
  return (
    <Screen edges={['bottom']}>
      <EmptyState icon={{ ios: 'questionmark.circle', android: 'help' }} title={t('mobile.timetable.classNotFound.title')} body={t('mobile.timetable.classNotFound.body')} />
    </Screen>
  );
}

function ClassWeekFor({ classId, schoolId, date }: { classId: string; schoolId: string; date: string | undefined }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const now = useClock(60_000);
  const caps = useTimetableCapabilities(schoolId);
  const enabled = caps.data?.enabled === true;
  const zone = caps.data?.timeZone ?? 'UTC';
  const today = localDateIn(zone, now);
  const [pickedDate, setPickedDate] = useState<string | null>(typeof date === 'string' && isCivilDate(date) ? date : null);
  const [refreshing, setRefreshing] = useState(false);
  const anchor = pickedDate ?? today;
  const week = useClassWeek(schoolId, classId, anchor, enabled);

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([caps.refetch(), week.refetch()]);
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
      <ScreenBand title={week.data?.className ?? t('mobile.timetable.classTitle')} subtitle={week.data?.className ? t('mobile.timetable.classTitle') : null} icon={{ ios: 'calendar.badge.clock', android: 'calendar_clock' }} />
      {caps.isPending ? (
        <View style={{ paddingVertical: spacing[8] }}>
          <ActivityIndicator color={colors.primary} />
        </View>
      ) : caps.isError ? (
        <ProblemBanner error={caps.error} fallbackTitle={t('mobile.timetable.loadFailed.title')} fallbackBody={t('mobile.timetable.loadFailed.body')} onRetry={() => void caps.refetch()} />
      ) : !enabled ? (
        <EmptyState icon={{ ios: 'calendar.badge.exclamationmark', android: 'event_busy' }} title={t('mobile.timetable.unavailable.title')} body={t('mobile.timetable.unavailable.body')} />
      ) : (
        <>
          <WeekNav anchor={anchor} today={today} onShift={(weeks) => setPickedDate(shiftWeek(anchor, weeks))} onToday={() => setPickedDate(null)} />
          {week.isPending && !week.data ? (
            <View style={{ paddingVertical: spacing[6] }}>
              <ActivityIndicator color={colors.primary} />
            </View>
          ) : week.isError && !week.data ? (
            <ProblemBanner error={week.error} fallbackTitle={t('mobile.timetable.loadFailed.title')} fallbackBody={t('mobile.timetable.loadFailed.body')} onRetry={() => void week.refetch()} />
          ) : week.data ? (
            <WeekView week={week.data} anchor={anchor} today={today} displayZone={zone} showClass={false} emptyTitle={t('mobile.timetable.empty.title')} />
          ) : null}
        </>
      )}
    </Screen>
  );
}
