import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { joinStateOf, learnerFilterOptions, learnerNameOf, referenceOf } from '@/lib/lessons/rules';
import { useBookings } from '@/lib/lessons/queries';
import type { Booking, Scope } from '@/lib/lessons/types';
import { KIND_LABEL } from '@/lib/tutoring/labels';
import { serviceKind } from '@/lib/tutoring/lessons';
import { useLearners } from '@/lib/tutoring/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { LessonsSwitch } from '../home/lessons-switch';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { ChipSelect } from '../tutoring/chips';
import { Button, EmptyState, SegmentedControl, Text } from '../ui';

import { StatusPill, useLessonTime } from './parts';
import { useNow } from './use-now';

/**
 * "My lessons": upcoming and past lessons of the adult's learners (the API's two scopes, paged), optionally of one child. Each row
 * is the tutor, the child's first name, the day and time in the person's zone and calendar, the kind, the status and Join (from ten
 * minutes before the start, from the booking's own capabilities). Held, paid, cancelled or refunded: the row opens the lesson.
 */
export function MyLessonsView() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [scope, setScope] = useState<Scope>('UPCOMING');
  const [learnerId, setLearnerId] = useState<string | undefined>(undefined);
  const learners = useLearners();
  const options = learnerFilterOptions(learners.data?.items);

  return (
    <View style={{ gap: spacing[4] }}>
      <LessonsSwitch active="online" />
      <SegmentedControl
        accessibilityLabel={t('mobile.lessons.list.scope')}
        options={[
          { value: 'UPCOMING', label: t('mobile.lessons.list.upcoming') },
          { value: 'PAST', label: t('mobile.lessons.list.past') },
        ]}
        value={scope}
        onChange={setScope}
      />
      {options.length > 1 ? (
        <ChipSelect
          clearable
          accessibilityLabel={t('mobile.lessons.list.child')}
          options={options.map((option) => ({ value: option.id, label: option.name }))}
          selected={learnerId ? [learnerId] : []}
          onChange={([next]) => setLearnerId(next)}
        />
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
        {scope === 'UPCOMING' ? <Button variant="ghost" label={t('mobile.lessons.list.find')} onPress={() => router.replace('/tutor-directory')} /> : null}
      </EmptyState>
    );
  }
  return (
    <View accessibilityLabel={t('mobile.lessons.list.rows')} style={{ gap: spacing[3] }}>
      {rows.map((booking) => (
        <Row key={booking.id} booking={booking} />
      ))}
      {bookings.isError ? <Failure error={bookings.error} fallback={t('mobile.lessons.list.loadFailed')} onRetry={() => void bookings.fetchNextPage()} /> : null}
      {bookings.hasNextPage && !bookings.isError ? <Button variant="ghost" label={t('mobile.tutorDirectory.more')} loading={bookings.isFetchingNextPage} onPress={() => void bookings.fetchNextPage()} /> : null}
    </View>
  );
}

function Row({ booking }: { booking: Booking }) {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  const lessonTime = useLessonTime();
  const paid = booking.status === 'CONFIRMED' || booking.status === 'IN_PROGRESS';
  const now = useNow(paid, 30_000);
  const time = lessonTime(booking.startsAt, booking.timeZone);
  const learner = learnerNameOf(booking);
  const tutor = booking.tutor?.displayName ?? t('mobile.lessons.confirm.tutorFallback');
  const kind = t(KIND_LABEL[serviceKind({ deliveryMode: 'ONLINE', mediaFormat: booking.mediaFormat === 'AUDIO' ? 'AUDIO' : 'VIDEO' })]);
  const joinable = joinStateOf(booking, now) === 'open';
  const reference = referenceOf(booking.reference);
  const open = () => router.push({ pathname: '/tutor-directory/lesson/[bookingId]', params: { bookingId: booking.id! } });

  return (
    <View style={{ gap: spacing[2] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={[tutor, learner, time.when, kind, reference, t(`mobile.lessons.status.${booking.status ?? 'HELD'}`)].filter(Boolean).join(', ')}
        onPress={open}
        style={{ gap: spacing[1], padding: spacing[4], borderRadius: radii['2xl'], borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
        <StatusPill status={booking.status} />
        <Text variant="heading">{tutor}</Text>
        {learner ? <Text variant="label">{t('mobile.lessons.detail.for', { name: learner })}</Text> : null}
        <Text>{time.when}</Text>
        <Text variant="caption">{`${kind} · ${t('mobile.lessons.confirm.length', { minutes: booking.durationMinutes ?? 0 })}`}</Text>
        {reference ? <Text variant="caption">{reference}</Text> : null}
      </Pressable>
      {joinable && booking.id ? <Button label={t('mobile.lessons.join.join')} onPress={() => router.push({ pathname: '/tutor-classroom/[bookingId]', params: { bookingId: booking.id! } })} /> : null}
    </View>
  );
}
