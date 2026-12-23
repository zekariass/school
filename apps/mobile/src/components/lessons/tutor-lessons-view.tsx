import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { usePreferences } from '@/lib/preferences/preferences-provider';
import { isReportableLesson, joinStateOf, knownAgeBand, knownCancelCode, knownCancelledBy, referenceOf } from '@/lib/lessons/rules';
import { useLessons } from '@/lib/lessons/queries';
import type { Lesson, Scope } from '@/lib/lessons/types';
import { localName } from '@/lib/tutor-directory/model';
import { KIND_LABEL } from '@/lib/tutoring/labels';
import { serviceKind } from '@/lib/tutoring/lessons';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Failure, NeedsConnection } from '../tutor-directory/states';
import { Button, Card, EmptyState, SegmentedControl, Text } from '../ui';

import { TutorCancelSheet } from './lesson-sheets';
import { ReportLesson } from './report-lesson';
import { StatusPill, useLessonTime } from './parts';
import { useNow } from './use-now';

/**
 * The tutor's lessons: upcoming and past paid lessons (the API's two scopes, paged). The learner is shown as a first name, an age
 * band and a grade only; nothing about the family or the payment. Join as the host from ten minutes before (the booking's own
 * capabilities), Cancel with a tutor's reason (the family is refunded in full and it counts on the tutor's record).
 */
export function TutorLessonsView() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [scope, setScope] = useState<Scope>('UPCOMING');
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
      <Lessons scope={scope} />
    </View>
  );
}

function Lessons({ scope }: { scope: Scope }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const lessons = useLessons(scope);
  const retry = () => void lessons.refetch();
  if (lessons.isError && !lessons.data) return <Failure error={lessons.error} fallback={t('mobile.lessons.tutor.loadFailed')} onRetry={retry} />;
  if (!lessons.data) return lessons.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  const rows = lessons.data.pages.flatMap((page) => page.items);
  if (rows.length === 0) {
    return (
      <EmptyState
        icon={{ ios: 'calendar', android: 'calendar_month' }}
        title={t(scope === 'UPCOMING' ? 'mobile.lessons.tutor.emptyUpcomingTitle' : 'mobile.lessons.tutor.emptyPastTitle')}
        body={t(scope === 'UPCOMING' ? 'mobile.lessons.tutor.emptyUpcomingBody' : 'mobile.lessons.tutor.emptyPastBody')}
      />
    );
  }
  return (
    <View accessibilityLabel={t('mobile.lessons.list.rows')} style={{ gap: spacing[3] }}>
      {rows.map((lesson) => (
        <LessonCard key={lesson.id} lesson={lesson} />
      ))}
      {lessons.isError ? <Failure error={lessons.error} fallback={t('mobile.lessons.tutor.loadFailed')} onRetry={() => void lessons.fetchNextPage()} /> : null}
      {lessons.hasNextPage && !lessons.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={lessons.isFetchingNextPage} onPress={() => void lessons.fetchNextPage()} /> : null}
    </View>
  );
}

function LessonCard({ lesson }: { lesson: Lesson }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const lessonTime = useLessonTime();
  const [cancelling, setCancelling] = useState(false);
  const live = lesson.status === 'CONFIRMED' || lesson.status === 'IN_PROGRESS';
  const now = useNow(live, 30_000);
  const time = lessonTime(lesson.startsAt, lesson.timeZone);
  const band = knownAgeBand(lesson.learner?.ageBand);
  const grade = localName(lesson.learner?.grade?.name, locale) || lesson.learner?.gradeLabel || '';
  const detail = [band ? t(`mobile.lessons.tutor.ageBand.${band}`) : '', grade ? t('mobile.tutoring.children.grade', { grade }) : ''].filter(Boolean).join(' · ');
  const joinable = joinStateOf(lesson, now) === 'open';
  const kind = t(KIND_LABEL[serviceKind({ deliveryMode: 'ONLINE', mediaFormat: lesson.mediaFormat === 'AUDIO' ? 'AUDIO' : 'VIDEO' })]);
  const cancelledBy = knownCancelledBy(lesson.cancellation?.byRole);
  const reference = referenceOf(lesson.reference);

  return (
    <Card>
      <StatusPill status={lesson.status} />
      <Text variant="heading">{lesson.learner?.firstName ?? t('mobile.lessons.tutor.learnerFallback')}</Text>
      {detail ? <Text variant="caption">{detail}</Text> : null}
      <Text variant="label">{time.when}</Text>
      <Text variant="caption">{time.zone}</Text>
      <Text variant="caption">{`${kind} · ${t('mobile.lessons.confirm.length', { minutes: lesson.durationMinutes ?? 0 })}`}</Text>
      {reference ? <Text variant="caption" selectable>{reference}</Text> : null}
      {cancelledBy ? <Text variant="caption">{`${t(`mobile.lessons.cancelledBy.${cancelledBy}`)} · ${t(`mobile.lessons.reasons.${knownCancelCode(lesson.cancellation?.reasonCode)}`)}`}</Text> : null}
      {joinable && lesson.id ? <Button label={t('mobile.lessons.tutor.start')} onPress={() => router.push({ pathname: '/tutor-classroom/[bookingId]', params: { bookingId: lesson.id!, host: '1' } })} /> : null}
      {lesson.capabilities?.canCancel === true && lesson.id ? <Button variant="destructive" label={t('mobile.lessons.tutor.cancel')} onPress={() => setCancelling(true)} /> : null}
      {isReportableLesson(lesson.status) && lesson.id ? <ReportLesson bookingId={lesson.id} /> : null}
      {cancelling && lesson.id ? <TutorCancelSheet bookingId={lesson.id} onClose={() => setCancelling(false)} /> : null}
    </Card>
  );
}
