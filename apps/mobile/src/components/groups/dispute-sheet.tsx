import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { ApiRequestError } from '@/lib/api-error';
import { gk } from '@/lib/groups/keys';
import { disputeGroupSession } from '@/lib/groups/requests';
import { DISPUTE_NOTE_MAX } from '@/lib/lessons/rules';
import { DISPUTE_REASONS, type DisputeReason } from '@/lib/lessons/types';

import { ProblemBanner } from '../problem-banner';
import { ChipSelect } from '../tutoring/chips';
import { Button, Sheet, Text, TextField } from '../ui';

/**
 * M47c: the family reports a problem with one held class, from the session's own `canDispute` (the API's window and rules; the screen
 * never computes them): a reason from the lessons' closed list and an optional note of at most 1,000 characters that only platform
 * operations read. The note lives in this sheet's state only (never stored, logged or queued: a report needs a connection), the call is
 * not idempotent (a repeat is the API's 409, shown in its words) and the answer replaces the enrolment on the screen.
 */
export function GroupDisputeSheet({ enrolmentId, sessionId, until, onClose }: { enrolmentId: string; sessionId: string; until: string; onClose: () => void }) {
  const t = useTranslations();
  const client = useQueryClient();
  const [reason, setReason] = useState<DisputeReason | null>(null);
  const [note, setNote] = useState('');
  const dispute = useMutation({
    gcTime: 0,
    // A report is sensitive: offline it fails at once and is never queued to run later on its own.
    networkMode: 'always',
    mutationFn: () => disputeGroupSession(enrolmentId, sessionId, { reasonCode: reason!, ...(note.trim() ? { note: note.trim() } : {}) }),
    onSuccess: (updated) => {
      client.setQueryData(gk.enrolment(enrolmentId), updated);
      void client.invalidateQueries({ queryKey: gk.enrolmentsRoot });
      onClose();
    },
  });
  useAnnounce(dispute.error instanceof ApiRequestError ? dispute.error.problem?.detail : null);

  return (
    <Sheet visible avoidKeyboard title={t('mobile.groups.dispute.title')} onClose={onClose}>
      <Text>{until ? t('mobile.groups.dispute.body', { until }) : t('mobile.groups.dispute.bodyNoDate')}</Text>
      <ChipSelect
        accessibilityLabel={t('mobile.groups.dispute.reason')}
        options={DISPUTE_REASONS.map((code) => ({ value: code, label: t(`mobile.lessons.dispute.reasons.${code}`) }))}
        selected={reason ? [reason] : []}
        onChange={([next]) => setReason(next ?? null)}
      />
      <TextField
        label={t('mobile.groups.dispute.note')}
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
      {dispute.isError ? <ProblemBanner error={dispute.error} fallbackTitle={t('mobile.groups.dispute.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button label={t('mobile.groups.dispute.send')} disabled={!reason} loading={dispute.isPending} onPress={() => dispute.mutate()} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}
