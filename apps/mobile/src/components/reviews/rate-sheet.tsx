import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { useRef, useState } from 'react';
import { useTranslations } from 'use-intl';

import { gk } from '@/lib/groups/keys';
import { bookingKey } from '@/lib/lessons/keys';
import { rvk } from '@/lib/reviews/keys';
import { codePointCount, createBody, draftProblem, editBody, isEditing, isRating, limitCodePoints } from '@/lib/reviews/rules';
import { createReview, editReview } from '@/lib/reviews/requests';
import { reviewSendOptions, sendThrough } from '@/lib/reviews/send';
import { REVIEW_TEXT_MAX, type OwnReview, type Rating, type ReviewCreate, type ReviewEdit, type ReviewSource } from '@/lib/reviews/types';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';

import { ProblemBanner } from '../problem-banner';
import { Button, Sheet, Text, TextField } from '../ui';

import { StarPicker } from './stars';

/** What goes into the one request: a new review (with its key) or the one edit. Dropped from the mutation cache right after the call. */
type Job = { kind: 'create'; source: ReviewSource; body: ReviewCreate; key: string } | { kind: 'edit'; reviewId: string; body: ReviewEdit };

/**
 * "Rate this lesson" and "Edit your review": a rating from 1 to 5 (a radio group of stars) and optional words, plain text of at most
 * 1,000 code points. What is typed lives in this sheet's state and goes to the one request; it is never stored, logged, put in a
 * route or kept in the mutation cache (`reviewSendOptions`: `gcTime: 0`, `networkMode: 'always'`, reset after every outcome). The
 * `Idempotency-Key` of a new review stays the same only while the same unchanged request is retried after a lost answer. The API's
 * refusal (window closed, already reviewed, not allowed) is shown in its own words; offline the sheet says so and nothing is queued.
 */
export function RateSheet({ source, current, onClose }: { source: ReviewSource; current?: OwnReview | undefined; onClose: () => void }) {
  const t = useTranslations();
  const client = useQueryClient();
  const editing = isEditing(current);
  const [rating, setRating] = useState<Rating | undefined>(editing && isRating(current.rating) ? current.rating : undefined);
  const [text, setText] = useState(current?.text ?? '');
  const [shown, setShown] = useState(false);
  const [failure, setFailure] = useState<{ error: unknown } | null>(null);
  const attempt = useRef<Attempt | null>(null);
  const busy = useRef(false);
  const mutation = useMutation(
    reviewSendOptions((job: Job) => (job.kind === 'create' ? createReview(job.source, job.body, job.key) : editReview(job.reviewId, job.body))),
  );
  const problem = draftProblem(rating, text);
  const ratingError = shown && problem === 'rating' ? t('mobile.reviews.rate.ratingRequired') : null;
  const textError = shown && problem === 'tooLong' ? t('mobile.reviews.rate.tooLong', { max: REVIEW_TEXT_MAX }) : null;

  async function submit() {
    if (busy.current) return;
    setShown(true);
    if (problem || !rating) return;
    let job: Job;
    if (editing && current.id) {
      const body = editBody(current, rating, text);
      // Nothing changed: there is nothing to ask the API for.
      if (!body) return onClose();
      job = { kind: 'edit', reviewId: current.id, body };
    } else {
      const body = createBody(rating, text);
      attempt.current = attemptFor(attempt.current, { source, body }, randomUUID);
      job = { kind: 'create', source, body, key: attempt.current.key };
    }
    busy.current = true;
    setFailure(null);
    const result = await sendThrough({ run: mutation.mutateAsync, reset: mutation.reset }, job);
    busy.current = false;
    if (!result.ok) return setFailure({ error: result.error });
    attempt.current = null;
    // The lesson or the class says what may be done now (the review, its edit and its withdrawal), so it is read again.
    await Promise.all([
      client.invalidateQueries({ queryKey: source.kind === 'booking' ? bookingKey(source.id) : gk.enrolment(source.id) }),
      client.invalidateQueries({ queryKey: rvk.root }),
    ]);
    onClose();
  }

  return (
    <Sheet visible avoidKeyboard title={editing ? t('mobile.reviews.rate.editTitle') : t(source.kind === 'booking' ? 'mobile.reviews.rate.titleLesson' : 'mobile.reviews.rate.titleClass')} onClose={onClose}>
      <Text>{editing ? t('mobile.reviews.rate.editBody') : t('mobile.reviews.rate.body')}</Text>
      <StarPicker
        value={rating}
        legend={t('mobile.reviews.rate.rating')}
        error={ratingError}
        onChange={(next) => {
          setRating(next);
          setFailure(null);
        }}
      />
      <TextField
        label={t('mobile.reviews.rate.text')}
        hint={t('mobile.reviews.rate.hint', { count: codePointCount(text), max: REVIEW_TEXT_MAX })}
        error={textError ?? undefined}
        value={text}
        onChangeText={(next) => {
          setText(limitCodePoints(next, REVIEW_TEXT_MAX));
          setFailure(null);
        }}
        // The most a thousand code points can take in UTF-16 units: a backstop; the count above is the limit.
        maxLength={REVIEW_TEXT_MAX * 2}
        multiline
        style={{ minHeight: 120, textAlignVertical: 'top', paddingTop: 12 }}
        autoComplete="off"
        importantForAutofill="no"
      />
      {failure ? <ProblemBanner error={failure.error} fallbackTitle={t('mobile.reviews.rate.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button label={editing ? t('mobile.reviews.rate.saveEdit') : t('mobile.reviews.rate.submit')} loading={mutation.isPending} onPress={() => void submit()} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}
