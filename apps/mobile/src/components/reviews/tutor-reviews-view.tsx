import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { useRef, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { rvk } from '@/lib/reviews/keys';
import { useTutorReviews } from '@/lib/reviews/queries';
import { replyToReview } from '@/lib/reviews/requests';
import { averageText, codePointCount, limitCodePoints, publicMinimum, replyProblem, showsTutorRating, tutorReviewsState } from '@/lib/reviews/rules';
import { reviewSendOptions, sendThrough } from '@/lib/reviews/send';
import { REVIEW_TEXT_MAX } from '@/lib/reviews/types';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { Button, Card, EmptyState, Sheet, Text, TextField } from '../ui';

import { ReviewCard } from './review-card';
import { StarRow } from './stars';

/**
 * The tutor's own reviews: the summary (how many, the average, and whether families see them yet: they do only from the platform's
 * minimum number of different families), then every published review as the public reads it (a role label, the level or age group,
 * the subject, the stars and the words: never who wrote it), each with Reply until the tutor has given the one public reply, and
 * Report. Until the minimum is met the API sends no review and no count, and the screen says so ("once at least N families"). The
 * words live in memory only.
 */
export function TutorReviewsView() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const reviews = useTutorReviews();
  const retry = () => void reviews.refetch();
  if (reviews.isError && !reviews.data) return <Failure error={reviews.error} fallback={t('mobile.reviews.tutor.loadFailed')} onRetry={retry} />;
  if (!reviews.data) return reviews.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;

  const summary = reviews.data.pages[0]?.summary;
  const state = tutorReviewsState(summary);
  const items = reviews.data.pages.flatMap((page) => page.items ?? []);
  const minimum = publicMinimum(summary);

  return (
    <View style={{ gap: spacing[4] }}>
      <Text tone="muted">{t('mobile.reviews.tutor.hint')}</Text>
      {state === 'off' ? <EmptyState icon={{ ios: 'star', android: 'star_border' }} title={t('mobile.reviews.tutor.offTitle')} body={t('mobile.reviews.tutor.off')} /> : null}
      {state === 'notPublic' ? (
        <Card accessibilityRole="summary">
          <Text variant="heading">{t('mobile.reviews.tutor.notShownTitle')}</Text>
          <Text>{minimum ? t('mobile.reviews.tutor.notShown', { min: minimum }) : t('mobile.reviews.tutor.notShownNoMin')}</Text>
        </Card>
      ) : null}
      {showsTutorRating(summary) ? (
        <Card>
          <View style={{ flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: spacing[2] }}>
            <StarRow value={summary?.average} size={22} />
            <Text variant="label">{averageText(summary?.average)}</Text>
            <Text variant="caption">{t('mobile.reviews.tutor.count', { count: summary?.count ?? 0 })}</Text>
          </View>
          <Text variant="caption">{t('mobile.reviews.tutor.shown')}</Text>
        </Card>
      ) : null}
      {state === 'public' && items.length === 0 ? (
        <EmptyState icon={{ ios: 'star', android: 'star_border' }} title={t('mobile.reviews.tutor.emptyTitle')} body={t('mobile.reviews.tutor.empty')} />
      ) : null}
      {items.map((review) => (
        <ReviewCard key={review.id} review={{ ...review, body: review.text }} reportable>
          {review.canReply === true && review.id ? <ReplyButton reviewId={review.id} /> : null}
        </ReviewCard>
      ))}
      {reviews.isError ? <Failure error={reviews.error} fallback={t('mobile.reviews.tutor.loadFailed')} onRetry={() => void reviews.fetchNextPage()} /> : null}
      {reviews.hasNextPage && !reviews.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={reviews.isFetchingNextPage} onPress={() => void reviews.fetchNextPage()} /> : null}
    </View>
  );
}

function ReplyButton({ reviewId }: { reviewId: string }) {
  const t = useTranslations();
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button variant="secondary" label={t('mobile.reviews.tutor.reply')} onPress={() => setOpen(true)} />
      {open ? <ReplySheet reviewId={reviewId} onClose={() => setOpen(false)} /> : null}
    </>
  );
}

/**
 * The tutor's one reply: plain text of 1 to 1,000 code points, public next to the review; it cannot be changed afterwards (the sheet
 * says so). The words live in this sheet's state and the one request (never stored, logged or left in the mutation cache); the
 * `Idempotency-Key` is kept only while the same reply is retried.
 */
function ReplySheet({ reviewId, onClose }: { reviewId: string; onClose: () => void }) {
  const t = useTranslations();
  const client = useQueryClient();
  const [text, setText] = useState('');
  const [shown, setShown] = useState(false);
  const [failure, setFailure] = useState<{ error: unknown } | null>(null);
  const attempt = useRef<Attempt | null>(null);
  const busy = useRef(false);
  const mutation = useMutation(reviewSendOptions((job: { text: string; key: string }) => replyToReview(reviewId, job.text, job.key)));
  const problem = replyProblem(text);
  const error = shown && problem ? (problem === 'empty' ? t('mobile.reviews.tutor.replyEmpty') : t('mobile.reviews.tutor.replyTooLong', { max: REVIEW_TEXT_MAX })) : undefined;

  async function submit() {
    if (busy.current) return;
    setShown(true);
    if (problem) return;
    const body = text.trim();
    attempt.current = attemptFor(attempt.current, { reviewId, body }, randomUUID);
    busy.current = true;
    setFailure(null);
    const result = await sendThrough({ run: mutation.mutateAsync, reset: mutation.reset }, { text: body, key: attempt.current.key });
    busy.current = false;
    if (!result.ok) return setFailure({ error: result.error });
    attempt.current = null;
    await client.invalidateQueries({ queryKey: rvk.root });
    onClose();
  }

  return (
    <Sheet visible avoidKeyboard title={t('mobile.reviews.tutor.replyTitle')} onClose={onClose}>
      <Text>{t('mobile.reviews.tutor.replyBody')}</Text>
      <TextField
        label={t('mobile.reviews.tutor.replyText')}
        hint={t('mobile.reviews.tutor.replyHint', { count: codePointCount(text), max: REVIEW_TEXT_MAX })}
        error={error}
        value={text}
        onChangeText={(next) => {
          setText(limitCodePoints(next, REVIEW_TEXT_MAX));
          setFailure(null);
        }}
        maxLength={REVIEW_TEXT_MAX * 2}
        multiline
        style={{ minHeight: 120, textAlignVertical: 'top', paddingTop: 12 }}
        autoComplete="off"
        importantForAutofill="no"
      />
      {failure ? <ProblemBanner error={failure.error} fallbackTitle={t('mobile.reviews.tutor.replyFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button label={t('mobile.reviews.tutor.replySubmit')} loading={mutation.isPending} onPress={() => void submit()} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}
