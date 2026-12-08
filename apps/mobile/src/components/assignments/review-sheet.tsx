import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { problemOf } from '@/lib/api-error';
import { LIMITS, needsConnection } from '@/lib/assignments/model';
import { refreshAssignments } from '@/lib/assignments/queries';
import { reviewSubmission } from '@/lib/assignments/requests';
import type { ReviewAction, Submission } from '@/lib/assignments/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Chips } from '../feed/chips';
import { Button, Sheet, Text, TextField } from '../ui';

import { AttemptsContributions } from './contributions';
import { FilesView } from './files-view';

const ACTIONS: readonly ReviewAction[] = ['RETURN', 'REQUEST_RESUBMISSION'];

const ACTION_LABEL = {
  RETURN: 'mobile.assignments.review.return',
  REQUEST_RESUBMISSION: 'mobile.assignments.review.again',
} as const satisfies Record<ReviewAction, string>;

const ACTION_HINT = {
  RETURN: 'mobile.assignments.review.returnHint',
  REQUEST_RESUBMISSION: 'mobile.assignments.review.againHint',
} as const satisfies Record<ReviewAction, string>;

const SEND_LABEL = {
  RETURN: 'mobile.assignments.review.sendReturn',
  REQUEST_RESUBMISSION: 'mobile.assignments.review.sendAgain',
} as const satisfies Record<ReviewAction, string>;

/**
 * A reviewing teacher answers a handed-in attempt: return it with feedback, or ask for another try. The work is shown above the
 * words (plain text) so it can be read while answering. The feedback stays in this sheet's state until it is sent or the sheet
 * closes, and is never put anywhere else. The API decides again; its refusal is shown in its own words.
 */
export function ReviewSheet({ attempt, studentName, schoolId, onClose }: { attempt: Submission | null; studentName: string; schoolId: string; onClose: () => void }) {
  return (
    <Sheet visible={!!attempt} onClose={onClose}>
      {attempt ? <ReviewBody key={attempt.id} attempt={attempt} studentName={studentName} schoolId={schoolId} onClose={onClose} /> : null}
    </Sheet>
  );
}

function ReviewBody({ attempt, studentName, schoolId, onClose }: { attempt: Submission; studentName: string; schoolId: string; onClose: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const [action, setAction] = useState<ReviewAction>('RETURN');
  const [feedback, setFeedback] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const trimmed = feedback.trim();

  async function send() {
    if (busy) return;
    setBusy(true);
    setError(null);
    try {
      await reviewSubmission(schoolId, attempt.assignmentId, attempt.id, action, trimmed || undefined);
      await refreshAssignments(queryClient);
      onClose();
    } catch (failure) {
      setError(needsConnection(failure) ? t('mobile.assignments.review.offline') : (problemOf(failure)?.detail ?? t('mobile.assignments.review.failed')));
    } finally {
      setBusy(false);
    }
  }

  return (
    <View style={{ gap: spacing[4] }}>
      <Text variant="heading">{t('mobile.assignments.review.title', { name: studentName })}</Text>
      {attempt.textContent ? <Text>{attempt.textContent}</Text> : null}
      <FilesView files={attempt.files} title={studentName} />
      <AttemptsContributions attempt={attempt} schoolId={schoolId} />
      {attempt.groupId ? <Text variant="caption">{t('mobile.assignments.team.reviewHint')}</Text> : null}
      <Chips<ReviewAction>
        accessibilityLabel={t('mobile.assignments.review.choose')}
        value={action}
        onChange={(value) => {
          setAction(value);
          setError(null);
        }}
        chips={ACTIONS.map((value) => ({ value, label: t(ACTION_LABEL[value]) }))}
      />
      <Text variant="caption">{t(ACTION_HINT[action])}</Text>
      <TextField
        label={t('mobile.assignments.review.feedbackLabel')}
        hint={t('mobile.assignments.review.feedbackHint')}
        value={feedback}
        onChangeText={setFeedback}
        multiline
        maxLength={LIMITS.feedback}
        style={{ minHeight: 100, textAlignVertical: 'top' }}
      />
      {error ? (
        <Text tone="destructive" accessibilityLiveRegion="polite">
          {error}
        </Text>
      ) : null}
      <View style={{ gap: spacing[2] }}>
        <Button label={t(SEND_LABEL[action])} loading={busy} onPress={() => void send()} />
        <Button variant="ghost" label={t('common.cancel')} onPress={onClose} />
      </View>
    </View>
  );
}
