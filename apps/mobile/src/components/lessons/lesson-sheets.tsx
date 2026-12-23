import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { ApiRequestError } from '@/lib/api-error';
import { bookingKey, bookingsRoot, lessonKey, lessonsRoot } from '@/lib/lessons/keys';
import { cancelBooking, cancelLesson, disputeBooking } from '@/lib/lessons/requests';
import { DISPUTE_NOTE_MAX } from '@/lib/lessons/rules';
import { DISPUTE_REASONS, FAMILY_CANCEL_REASONS, TUTOR_CANCEL_REASONS, type DisputeReason, type FamilyCancelReason, type TutorCancelReason } from '@/lib/lessons/types';

import { ProblemBanner } from '../problem-banner';
import { ChipSelect } from '../tutoring/chips';
import { Button, Sheet, Text, TextField } from '../ui';

import { useLessonTime } from './parts';

/**
 * The family cancels a paid lesson with a reason from the closed list. The 24-hour rule is the API's: the sheet says until when a
 * cancellation is free (`cancelFreeUntil`) and shows the API's own refusal after it (`tutoring.cancel_window_passed`). Nothing is
 * stored; the refund is returned by finance and shown on the lesson afterwards.
 */
export function CancelSheet({ bookingId, freeUntil, onClose }: { bookingId: string; freeUntil: string | undefined; onClose: () => void }) {
  const t = useTranslations();
  const client = useQueryClient();
  const lessonTime = useLessonTime();
  const [reason, setReason] = useState<FamilyCancelReason | null>(null);
  const cancel = useMutation({
    gcTime: 0,
    // Sensitive: offline it fails at once and is never queued or replayed later.
    networkMode: 'always',
    mutationFn: () => cancelBooking(bookingId, reason!),
    onSuccess: (booking) => {
      client.setQueryData(bookingKey(bookingId), booking);
      void client.invalidateQueries({ queryKey: bookingsRoot });
      onClose();
    },
  });
  useAnnounce(cancel.error instanceof ApiRequestError ? cancel.error.problem?.detail : null);
  const until = freeUntil ? lessonTime(freeUntil).when : '';

  return (
    <Sheet visible title={t('mobile.lessons.cancel.title')} onClose={onClose}>
      <Text>{t('mobile.lessons.cancel.body')}</Text>
      {until ? <Text variant="caption">{t('mobile.lessons.cancel.freeUntil', { time: until })}</Text> : null}
      <ChipSelect
        accessibilityLabel={t('mobile.lessons.cancel.reason')}
        options={FAMILY_CANCEL_REASONS.map((code) => ({ value: code, label: t(`mobile.lessons.reasons.${code}`) }))}
        selected={reason ? [reason] : []}
        onChange={([next]) => setReason(next ?? null)}
      />
      {cancel.isError ? <ProblemBanner error={cancel.error} fallbackTitle={t('mobile.lessons.cancel.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button variant="destructive" label={t('mobile.lessons.cancel.confirm')} disabled={!reason} loading={cancel.isPending} onPress={() => cancel.mutate()} />
      <Button variant="secondary" label={t('mobile.lessons.cancel.keep')} onPress={onClose} />
    </Sheet>
  );
}

/** The tutor cancels a lesson (running or not) with a tutor's reason code: the family is refunded in full and it counts on the tutor's record. */
export function TutorCancelSheet({ bookingId, onClose }: { bookingId: string; onClose: () => void }) {
  const t = useTranslations();
  const client = useQueryClient();
  const [reason, setReason] = useState<TutorCancelReason | null>(null);
  const cancel = useMutation({
    gcTime: 0,
    // Sensitive: offline it fails at once and is never queued or replayed later.
    networkMode: 'always',
    mutationFn: () => cancelLesson(bookingId, reason!),
    onSuccess: (lesson) => {
      client.setQueryData(lessonKey(bookingId), lesson);
      void client.invalidateQueries({ queryKey: lessonsRoot });
      onClose();
    },
  });
  useAnnounce(cancel.error instanceof ApiRequestError ? cancel.error.problem?.detail : null);

  return (
    <Sheet visible title={t('mobile.lessons.tutor.cancelTitle')} onClose={onClose}>
      <Text>{t('mobile.lessons.tutor.cancelBody')}</Text>
      <ChipSelect
        accessibilityLabel={t('mobile.lessons.cancel.reason')}
        options={TUTOR_CANCEL_REASONS.map((code) => ({ value: code, label: t(`mobile.lessons.reasons.${code}`) }))}
        selected={reason ? [reason] : []}
        onChange={([next]) => setReason(next ?? null)}
      />
      {cancel.isError ? <ProblemBanner error={cancel.error} fallbackTitle={t('mobile.lessons.cancel.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button variant="destructive" label={t('mobile.lessons.cancel.confirm')} disabled={!reason} loading={cancel.isPending} onPress={() => cancel.mutate()} />
      <Button variant="secondary" label={t('mobile.lessons.cancel.keep')} onPress={onClose} />
    </Sheet>
  );
}

/**
 * The family disputes a completed lesson: a reason code and an optional note of at most 1,000 characters (read by platform
 * operations only). A dispute is not idempotent, so no key is sent and the button is busy while it runs; a repeat is refused by the
 * API. The note lives in this sheet's state only: never a route, storage, a log or a toast.
 */
export function DisputeSheet({ bookingId, onClose }: { bookingId: string; onClose: () => void }) {
  const t = useTranslations();
  const client = useQueryClient();
  const [reason, setReason] = useState<DisputeReason | null>(null);
  const [note, setNote] = useState('');
  const dispute = useMutation({
    gcTime: 0,
    // Sensitive: offline it fails at once and is never queued or replayed later.
    networkMode: 'always',
    mutationFn: () => disputeBooking(bookingId, { reasonCode: reason!, ...(note.trim() ? { note: note.trim() } : {}) }),
    onSuccess: (booking) => {
      client.setQueryData(bookingKey(bookingId), booking);
      void client.invalidateQueries({ queryKey: bookingsRoot });
      onClose();
    },
  });
  useAnnounce(dispute.error instanceof ApiRequestError ? dispute.error.problem?.detail : null);

  return (
    <Sheet visible avoidKeyboard title={t('mobile.lessons.dispute.title')} onClose={onClose}>
      <Text>{t('mobile.lessons.dispute.body')}</Text>
      <ChipSelect
        accessibilityLabel={t('mobile.lessons.dispute.reason')}
        options={DISPUTE_REASONS.map((code) => ({ value: code, label: t(`mobile.lessons.dispute.reasons.${code}`) }))}
        selected={reason ? [reason] : []}
        onChange={([next]) => setReason(next ?? null)}
      />
      <TextField
          label={t('mobile.lessons.dispute.note')}
          hint={t('mobile.lessons.dispute.noteHint')}
          value={note}
          onChangeText={(text) => {
            setNote(text.slice(0, DISPUTE_NOTE_MAX));
            dispute.reset();
          }}
          maxLength={DISPUTE_NOTE_MAX}
          multiline
          style={{ minHeight: 120, textAlignVertical: 'top', paddingTop: 12 }}
          autoCorrect={false}
          autoComplete="off"
          importantForAutofill="no"
        />
      {dispute.isError ? <ProblemBanner error={dispute.error} fallbackTitle={t('mobile.lessons.dispute.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button label={t('mobile.lessons.dispute.send')} disabled={!reason} loading={dispute.isPending} onPress={() => dispute.mutate()} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}
