import { router } from 'expo-router';
import { useState } from 'react';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { ActivityIndicator, Pressable, ScrollView, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { joinStateOf, lessonDayLabel, learnerFilterOptions, learnerNameOf, referenceOf } from '@/lib/lessons/rules';
import { useBookings } from '@/lib/lessons/queries';
import type { Booking, Scope } from '@/lib/lessons/types';
import { KIND_LABEL } from '@/lib/tutoring/labels';
import { serviceKind } from '@/lib/tutoring/lessons';
import { useLearners } from '@/lib/tutoring/queries';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useLessonKinds } from '../home/lessons-switch';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { ChipSelect } from '../tutoring/chips';
import { Button, EmptyState, SegmentedControl, Tag, Text } from '../ui';

import { StatusPill, useLessonTime, useViewerZone } from './parts';
import { useNow } from './use-now';

/** The "All children" chip of the child filter (never a learner id: those are UUIDs). */
const ALL = 'all';

/** The catalog keys of the day tag (listed, so the catalog test sees them). */
const DAY_LABEL = { today: 'mobile.lessons.list.today', tomorrow: 'mobile.lessons.list.tomorrow' } as const;

/**
 * "My lessons": upcoming and past lessons of the adult's learners (the API's two scopes, paged), optionally of one child. Each row
 * is a tile with the weekday and time, the status (with "Today" or "Tomorrow" in the person's zone), the tutor, the child's first
 * name, the day and time in the person's zone and calendar, the kind, and Join (from ten minutes before the start, from the booking's
 * own capabilities) or the line saying when it opens. The reference is in the row's spoken label and on the lesson itself. Held, paid, cancelled or refunded: the row opens the lesson.
 */
export function MyLessonsView() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const kinds = useLessonKinds('online');
  const [scope, setScope] = useState<Scope>('UPCOMING');
  const [learnerId, setLearnerId] = useState<string | undefined>(undefined);
  const learners = useLearners();
  const options = learnerFilterOptions(learners.data?.items);

  return (
    <View style={{ gap: spacing[4] }}>
      <SegmentedControl
        accessibilityLabel={t('mobile.lessons.list.scope')}
        options={[
          { value: 'UPCOMING', label: t('mobile.lessons.list.upcoming') },
          { value: 'PAST', label: t('mobile.lessons.list.past') },
        ]}
        value={scope}
        onChange={setScope}
      />
      {kinds || options.length > 1 ? (
        // One row instead of two stacked ones: which kind of lesson (a switch of screens, only once there is something else) and,
        // after a divider, whose lessons (only with more than one learner).
        <ScrollView horizontal showsHorizontalScrollIndicator={false} style={{ flexGrow: 0 }} contentContainerStyle={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], paddingVertical: 2 }}>
          {kinds ? <ChipSelect accessibilityLabel={kinds.label} options={kinds.options} selected={['online']} onChange={([next]) => next && kinds.onChange(next)} /> : null}
          {kinds && options.length > 1 ? <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ width: 1, alignSelf: 'stretch', backgroundColor: colors.border }} /> : null}
          {options.length > 1 ? (
            <ChipSelect
              accessibilityLabel={t('mobile.lessons.list.child')}
              options={[{ value: ALL, label: t('mobile.lessons.list.allChildren') }, ...options.map((option) => ({ value: option.id, label: option.name }))]}
              selected={[learnerId ?? ALL]}
              onChange={([next]) => setLearnerId(next && next !== ALL ? next : undefined)}
            />
          ) : null}
        </ScrollView>
      ) : null}
      <Lessons scope={scope} learnerId={learnerId} />
    </View>
  );
}

function Lessons({ scope, learnerId }: { scope: Scope; learnerId: string | undefined }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const bookings = useBookings(scope, learnerId);
  const retry = () => void bookings.refetch();
  if (bookings.isError && !bookings.data) return <Failure error={bookings.error} fallback={t('mobile.lessons.list.loadFailed')} onRetry={retry} />;
  if (!bookings.data) return bookings.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  const rows = bookings.data.pages.flatMap((page) => page.items);
  if (rows.length === 0) {
    return (
      <EmptyState
        icon={{ ios: 'calendar', android: 'calendar_month' }}
        title={t(scope === 'UPCOMING' ? 'mobile.lessons.list.emptyUpcomingTitle' : 'mobile.lessons.list.emptyPastTitle')}
        body={t(scope === 'UPCOMING' ? 'mobile.lessons.list.emptyUpcomingBody' : 'mobile.lessons.list.emptyPastBody')}>
        {scope === 'UPCOMING' ? <Button variant="secondary" label={t('mobile.lessons.list.find')} onPress={() => router.replace('/tutor-directory')} /> : null}
      </EmptyState>
    );
  }
  return (
    <View accessibilityLabel={t('mobile.lessons.list.rows')} style={{ gap: spacing[3] }}>
      {rows.map((booking) => (
        <Row key={booking.id} booking={booking} />
      ))}
      {bookings.isError ? <Failure error={bookings.error} fallback={t('mobile.lessons.list.loadFailed')} onRetry={() => void bookings.fetchNextPage()} /> : null}
      {bookings.hasNextPage && !bookings.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={bookings.isFetchingNextPage} onPress={() => void bookings.fetchNextPage()} /> : null}
    </View>
  );
}

function Row({ booking }: { booking: Booking }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const lessonTime = useLessonTime();
  const zone = useViewerZone();
  const paid = booking.status === 'CONFIRMED' || booking.status === 'IN_PROGRESS';
  const now = useNow(paid, 30_000);
  const time = lessonTime(booking.startsAt, booking.timeZone);
  const learner = learnerNameOf(booking);
  const tutor = booking.tutor?.displayName ?? t('mobile.lessons.confirm.tutorFallback');
  const kind = t(KIND_LABEL[serviceKind({ deliveryMode: 'ONLINE', mediaFormat: booking.mediaFormat === 'AUDIO' ? 'AUDIO' : 'VIDEO' })]);
  const join = joinStateOf(booking, now);
  const day = lessonDayLabel(booking, now, zone);
  const reference = referenceOf(booking.reference);
  const open = () => router.push({ pathname: '/tutor-directory/lesson/[bookingId]', params: { bookingId: booking.id! } });

  return (
    <View style={{ gap: spacing[2] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={[tutor, learner, day ? t(DAY_LABEL[day]) : null, time.when, kind, reference, t(`mobile.lessons.status.${booking.status ?? 'HELD'}`)].filter(Boolean).join(', ')}
        onPress={open}
        style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
        <DateTile startsAt={booking.startsAt} zone={zone} />
        <View style={{ flex: 1, gap: spacing[1] }}>
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2], flexWrap: 'wrap' }}>
            <StatusPill status={booking.status} />
            {day ? <Tag tone="primary" label={t(DAY_LABEL[day])} /> : null}
          </View>
          <Text variant="heading" numberOfLines={1}>
            {tutor}
          </Text>
          {learner ? <Text variant="label">{t('mobile.lessons.detail.for', { name: learner })}</Text> : null}
          <Text variant="caption">{time.when}</Text>
          <Text variant="caption">{`${kind} · ${t('mobile.lessons.confirm.length', { minutes: booking.durationMinutes ?? 0 })}`}</Text>
        </View>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' } as SymbolViewProps['name']} size={16} tintColor={colors.mutedForeground} />
        </View>
      </Pressable>
      {join === 'open' && booking.id ? (
        <Button label={t('mobile.lessons.join.join')} onPress={() => router.push({ pathname: '/tutor-classroom/[bookingId]', params: { bookingId: booking.id! } })} />
      ) : join === 'later' ? (
        <Text variant="caption" style={{ paddingHorizontal: spacing[2] }}>
          {t('mobile.lessons.join.opensSoon')}
        </Text>
      ) : null}
    </View>
  );
}

/**
 * The start as a tile: the weekday and the time in the viewer's zone (both calendar-free, so the tile is right in every display
 * calendar; the full date in the person's calendar is the line beside it). Decoration for screen readers: the row's label has it.
 */
function DateTile({ startsAt, zone }: { startsAt: string | undefined; zone: string }) {
  const { locale } = usePreferences();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const ms = startsAt ? Date.parse(startsAt) : Number.NaN;
  if (Number.isNaN(ms)) return null;
  const weekday = new Intl.DateTimeFormat(locale, { timeZone: zone, weekday: 'short' }).format(ms);
  const clock = new Intl.DateTimeFormat(locale, { timeZone: zone, hour: 'numeric', minute: '2-digit' }).format(ms);
  return (
    <View
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={{ width: 72, paddingVertical: spacing[3], alignItems: 'center', gap: 2, borderRadius: radiusRoles.card, backgroundColor: colors.primarySoft }}>
      <Text variant="caption" dense style={{ color: colors.brand }}>
        {weekday}
      </Text>
      <Text variant="label" dense numberOfLines={1} adjustsFontSizeToFit style={{ color: colors.brand }}>
        {clock}
      </Text>
    </View>
  );
}
