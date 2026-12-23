import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { gk } from '@/lib/groups/keys';
import { bookingKey } from '@/lib/lessons/keys';
import { rvk } from '@/lib/reviews/keys';
import { withdrawReview } from '@/lib/reviews/requests';
import { ownStatus, reviewControl } from '@/lib/reviews/rules';
import { reviewSendOptions, sendThrough } from '@/lib/reviews/send';
import type { OwnReview, ReviewSource, ReviewState } from '@/lib/reviews/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useViewerZone } from '../lessons/parts';
import { ProblemBanner } from '../problem-banner';
import { Button, Card, Sheet, Text } from '../ui';

import { RateSheet } from './rate-sheet';
import { StarRow } from './stars';

/**
 * The review of a lesson or a class on the family's own screen. Everything comes from the API's `review` state of the booking or the
 * enrolment: absent while reviews are off in the country (nothing is drawn), `canReview` for "Rate", the family's own review with Edit
 * (once, while `canEdit`), Withdraw (while `canWithdraw`) and the tutor's reply. Whether a lesson is completed is the API's call: this
 * never looks at the lesson's status.
 */
export function ReviewPanel({ source, state }: { source: ReviewSource; state: ReviewState | undefined }) {
  const control = reviewControl(state);
  if (control === 'none') return null;
  if (control === 'write') return <WriteCard source={source} until={state?.reviewUntil} />;
  return <OwnReviewCard source={source} review={state?.review as OwnReview} />;
}

/** "Rate this lesson / class", with the date the window closes (the API's). */
function WriteCard({ source, until }: { source: ReviewSource; until: string | undefined }) {
  const t = useTranslations();
  const formatInstant = useFormatInstant(useViewerZone());
  const [rating, setRating] = useState(false);
  const date = until ? formatInstant(until) : '';
  return (
    <Card>
      <Text variant="heading">{t('mobile.reviews.own.rateTitle')}</Text>
      <Text>{t('mobile.reviews.own.rateBody')}</Text>
      {date ? <Text variant="caption">{t('mobile.reviews.own.until', { date })}</Text> : null}
      <Button label={t(source.kind === 'booking' ? 'mobile.reviews.own.rateLesson' : 'mobile.reviews.own.rateClass')} onPress={() => setRating(true)} />
      {rating ? <RateSheet source={source} onClose={() => setRating(false)} /> : null}
    </Card>
  );
}

function OwnReviewCard({ source, review }: { source: ReviewSource; review: OwnReview }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const formatInstant = useFormatInstant(useViewerZone());
  const [editing, setEditing] = useState(false);
  const [withdrawing, setWithdrawing] = useState(false);
  const status = ownStatus(review);
  const editUntil = review.canEdit === true && review.editableUntil ? formatInstant(review.editableUntil) : '';

  return (
    <Card>
      <Text variant="heading">{t('mobile.reviews.own.yours')}</Text>
      {status === 'withdrawn' ? (
        <Text tone="muted">{t('mobile.reviews.own.withdrawn')}</Text>
      ) : (
        <>
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
            <StarRow value={review.rating} size={22} />
            <Text variant="label">{t('mobile.reviews.own.outOf', { rating: review.rating ?? 0 })}</Text>
          </View>
          {review.text ? <Text>{review.text}</Text> : null}
          {status === 'hidden' ? (
            <View accessibilityRole="summary" style={{ borderWidth: 1, borderColor: colors.warning, borderRadius: radiusRoles.card, padding: spacing[3] }}>
              <Text variant="caption">{t('mobile.reviews.own.hidden')}</Text>
            </View>
          ) : null}
          {review.editedAt ? <Text variant="caption">{t('mobile.reviews.own.edited')}</Text> : null}
          {review.reply?.body ? (
            <View accessibilityRole="summary" style={{ gap: spacing[1], backgroundColor: colors.raised, borderRadius: radiusRoles.card, padding: spacing[3] }}>
              <Text variant="label">{t('mobile.reviews.own.reply')}</Text>
              <Text>{review.reply.body}</Text>
            </View>
          ) : null}
          {editUntil ? <Text variant="caption">{t('mobile.reviews.own.editUntil', { date: editUntil })}</Text> : null}
          {review.canEdit === true ? <Button variant="secondary" label={t('mobile.reviews.own.edit')} onPress={() => setEditing(true)} /> : null}
          {review.canWithdraw === true ? <Button variant="destructive" label={t('mobile.reviews.own.withdraw')} onPress={() => setWithdrawing(true)} /> : null}
        </>
      )}
      {editing ? <RateSheet source={source} current={review} onClose={() => setEditing(false)} /> : null}
      {withdrawing && review.id ? <WithdrawSheet source={source} reviewId={review.id} onClose={() => setWithdrawing(false)} /> : null}
    </Card>
  );
}

/** Withdrawing takes the words and the tutor's reply away and the review out of the count; the API refuses while a case holds it. */
function WithdrawSheet({ source, reviewId, onClose }: { source: ReviewSource; reviewId: string; onClose: () => void }) {
  const t = useTranslations();
  const client = useQueryClient();
  const [failure, setFailure] = useState<{ error: unknown } | null>(null);
  const busy = useRef(false);
  const mutation = useMutation(reviewSendOptions((id: string) => withdrawReview(id)));

  async function confirm() {
    if (busy.current) return;
    busy.current = true;
    setFailure(null);
    const result = await sendThrough({ run: mutation.mutateAsync, reset: mutation.reset }, reviewId);
    busy.current = false;
    if (!result.ok) return setFailure({ error: result.error });
    await Promise.all([
      client.invalidateQueries({ queryKey: source.kind === 'booking' ? bookingKey(source.id) : gk.enrolment(source.id) }),
      client.invalidateQueries({ queryKey: rvk.root }),
    ]);
    onClose();
  }

  return (
    <Sheet visible title={t('mobile.reviews.own.withdrawTitle')} onClose={onClose}>
      <Text>{t('mobile.reviews.own.withdrawBody')}</Text>
      {failure ? <ProblemBanner error={failure.error} fallbackTitle={t('mobile.reviews.own.withdrawFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button variant="destructive" label={t('mobile.reviews.own.withdrawConfirm')} loading={mutation.isPending} onPress={() => void confirm()} />
      <Button variant="secondary" label={t('mobile.reviews.own.withdrawKeep')} onPress={onClose} />
    </Sheet>
  );
}
