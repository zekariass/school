import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { isGone } from '@/lib/tutor-directory/model';
import { useBooking } from '@/lib/lessons/queries';
import { canWatch, hasReceipt, isReportableLesson, joinStateOf, knownCancelCode, knownCancelledBy, knownOutcome, learnerNameOf, referenceOf, refundLineOf } from '@/lib/lessons/rules';
import type { Booking } from '@/lib/lessons/types';
import { serviceKind, type ServiceKind } from '@/lib/tutoring/lessons';
import { KIND_LABEL } from '@/lib/tutoring/labels';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { ReviewPanel } from '../reviews/review-panel';
import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { Button, Card, Text } from '../ui';

import { CancelSheet, DisputeSheet } from './lesson-sheets';
import { PayCard } from './pay-card';
import { ReportLesson } from './report-lesson';
import { StatusPill, useLessonTime } from './parts';
import { useNow } from './use-now';

/** The kind of a booking: the lesson's classroom is online, with video or audio only. */
const kindOf = (booking: Booking): ServiceKind => serviceKind({ deliveryMode: 'ONLINE', mediaFormat: booking.mediaFormat === 'AUDIO' ? 'AUDIO' : 'VIDEO' });

/**
 * One lesson of the family: what it is, its status, the pay step while it is held, Join (from ten minutes before) and Watch,
 * Cancel (the API's rule and refusal), Dispute (a completed lesson inside the window), the dispute under review and its outcome,
 * who cancelled and why, and the refund line. Every control follows the booking's own `capabilities`; the API decides again.
 * A 404 is "nothing here".
 */
export function LessonDetail({ bookingId }: { bookingId: string }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const booking = useBooking(bookingId);
  const retry = () => void booking.refetch();

  if (booking.isError && isGone(booking.error)) return <NothingHere />;
  if (booking.isError && !booking.data) return <Failure error={booking.error} fallback={t('mobile.lessons.detail.loadFailed')} onRetry={retry} />;
  if (!booking.data) return booking.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  return <Body booking={booking.data} />;
}

function Body({ booking }: { booking: Booking }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const money = useMoney();
  const lessonTime = useLessonTime();
  const [sheet, setSheet] = useState<'cancel' | 'dispute' | null>(null);
  const paid = booking.status === 'CONFIRMED' || booking.status === 'IN_PROGRESS';
  const now = useNow(paid);
  const time = lessonTime(booking.startsAt, booking.timeZone);
  const join = joinStateOf(booking, now);
  const joinsAt = booking.capabilities?.joinOpensAt ? lessonTime(booking.capabilities.joinOpensAt).when : '';
  const learner = learnerNameOf(booking);
  const refund = refundLineOf(booking.refund);
  const reference = referenceOf(booking.reference);
  const cancelledBy = knownCancelledBy(booking.cancellation?.byRole);
  const outcome = knownOutcome(booking.dispute?.outcome);

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <StatusPill status={booking.status} />
        <Text variant="heading">{booking.tutor?.displayName ?? t('mobile.lessons.confirm.tutorFallback')}</Text>
        {reference ? (
          <Text variant="caption" selectable accessibilityLabel={t('mobile.lessons.detail.referenceLabel', { reference })}>
            {t('mobile.lessons.detail.reference', { reference })}
          </Text>
        ) : null}
        <Text>{t(KIND_LABEL[kindOf(booking)])}</Text>
        <Text variant="label">{learner ? t('mobile.lessons.detail.for', { name: learner }) : t('mobile.lessons.detail.forGone')}</Text>
        <Text variant="label">{time.when}</Text>
        <Text variant="caption">{time.zone}</Text>
        {time.tutorZone ? <Text variant="caption">{time.tutorZone}</Text> : null}
        <Text variant="caption">{t('mobile.lessons.confirm.length', { minutes: booking.durationMinutes ?? 0 })}</Text>
        {booking.priceMinor !== undefined && booking.currencyCode ? <Text variant="label">{money(booking.priceMinor, booking.currencyCode)}</Text> : null}
      </Card>

      <PayCard booking={booking} />

      {paid ? (
        <Card>
          <Text variant="heading">{t('mobile.lessons.join.title')}</Text>
          {join === 'open' ? (
            <>
              <Button label={t('mobile.lessons.join.join')} onPress={() => router.push({ pathname: '/tutor-classroom/[bookingId]', params: { bookingId: booking.id! } })} />
              {canWatch(booking, join) ? <Button variant="secondary" label={t('mobile.lessons.join.watch')} onPress={() => router.push({ pathname: '/tutor-classroom/[bookingId]', params: { bookingId: booking.id!, watch: '1' } })} /> : null}
            </>
          ) : (
            <Text variant="callout" tone="muted">{join === 'later' ? (joinsAt ? t('mobile.lessons.join.opensAt', { time: joinsAt }) : t('mobile.lessons.join.opensSoon')) : t('mobile.lessons.join.closed')}</Text>
          )}
          <Text variant="caption">{t('mobile.lessons.join.notRecorded')}</Text>
        </Card>
      ) : null}

      {booking.capabilities?.canCancel === true ? <Button variant="destructive" label={t('mobile.lessons.cancel.open')} onPress={() => setSheet('cancel')} /> : null}

      {hasReceipt(booking.status) && booking.id ? <Button variant="secondary" label={t('mobile.lessons.detail.receipt')} onPress={() => router.push({ pathname: '/tutor-directory/receipt/[bookingId]', params: { bookingId: booking.id! } })} /> : null}

      {booking.status === 'CANCELLED' || booking.status === 'REFUNDED' ? (
        <Card accessibilityRole="summary">
          <Text variant="heading">{t('mobile.lessons.detail.cancelledTitle')}</Text>
          {cancelledBy || booking.cancellation?.reasonCode ? (
            <Text variant="callout" tone="muted">
              {[cancelledBy ? t(`mobile.lessons.cancelledBy.${cancelledBy}`) : null, booking.cancellation?.reasonCode ? t(`mobile.lessons.reasons.${knownCancelCode(booking.cancellation.reasonCode)}`) : null].filter(Boolean).join(' · ')}
            </Text>
          ) : null}
        </Card>
      ) : null}

      {refund ? (
        <Card accessibilityRole="summary" style={{ borderWidth: 2, borderColor: colors.warningFill }}>
          <Text variant="heading">{t('mobile.lessons.refund.title')}</Text>
          <Text variant="callout" tone="muted">{t(`mobile.lessons.refund.${refund}`)}</Text>
          {booking.refund?.amountMinor !== undefined && booking.refund.currencyCode ? <Text variant="title">{money(booking.refund.amountMinor, booking.refund.currencyCode)}</Text> : null}
        </Card>
      ) : null}

      {booking.dispute ? (
        <Card accessibilityRole="summary">
          <Text variant="heading">{t('mobile.lessons.dispute.openTitle')}</Text>
          {booking.dispute.reasonCode ? <Text>{t(`mobile.lessons.dispute.reasons.${booking.dispute.reasonCode}`)}</Text> : null}
          <Text variant="caption">{outcome ? t(`mobile.lessons.dispute.outcome.${outcome}`) : t('mobile.lessons.dispute.underReview')}</Text>
        </Card>
      ) : null}

      {booking.capabilities?.canDispute === true ? <Button variant="secondary" label={t('mobile.lessons.dispute.open')} onPress={() => setSheet('dispute')} /> : null}

      {/* M50: absent while reviews are off in the country; otherwise "Rate this lesson" from the API's `review.canReview` and the family's own review. */}
      {booking.id ? <ReviewPanel source={{ kind: 'booking', id: booking.id }} state={booking.review} /> : null}

      {isReportableLesson(booking.status) && booking.id ? <ReportLesson bookingId={booking.id} /> : null}

      {sheet === 'cancel' && booking.id ? <CancelSheet bookingId={booking.id} freeUntil={booking.capabilities?.cancelFreeUntil} onClose={() => setSheet(null)} /> : null}
      {sheet === 'dispute' && booking.id ? <DisputeSheet bookingId={booking.id} onClose={() => setSheet(null)} /> : null}
    </View>
  );
}
