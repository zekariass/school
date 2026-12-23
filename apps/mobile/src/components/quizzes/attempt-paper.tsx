import { useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { usePreventRemove } from 'expo-router';
import { useEffect, useState } from 'react';
import { Alert, AppState, KeyboardAvoidingView, Platform, ScrollView, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { problemOf } from '@/lib/api-error';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { useIsOnline } from '@/lib/moderation/queries';
import { draftsFrom, entryFor, isAnswered, type AnswerDraft } from '@/lib/quizzes/answers';
import { Autosave, type SaveStatus } from '@/lib/quizzes/autosave';
import { clockFrom, formatRemaining, newerClock, remainingMs, warningFor, type ServerClock } from '@/lib/quizzes/clock';
import { classifySaveFailure, isOfflineError } from '@/lib/quizzes/errors';
import { cardsKey, paperKey } from '@/lib/quizzes/keys';
import { LAST_FLUSH_MS, SAVE_STATUS_LABEL, WARNING_LABEL, hasUnsaved } from '@/lib/quizzes/model';
import { received } from '@/lib/quizzes/queries';
import { saveAnswers, submitAttempt } from '@/lib/quizzes/requests';
import type { PaperAttempt } from '@/lib/quizzes/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Notice, Text } from '../ui';

import { QuestionInput } from './question-input';
import { SCREEN_INSET } from '@/lib/theme/layout';

export interface AttemptIds {
  schoolId: string;
  quizId: string;
  attemptId: string;
}

interface Props extends AttemptIds {
  attempt: PaperAttempt;
  receivedAt: number;
  /** Told when the server's time is over, so that the screen asks the API until it has ended the attempt. */
  onTimeUp: (timeUp: boolean) => void;
}

/**
 * The paper of a running attempt. What the student answers is kept in this component and in the saver, and sent to the API
 * only: never to the phone's storage, a route or a log. The countdown comes from the server's `serverTime` and `deadlineAt`
 * plus the monotonic clock; the phone's date is never read. Leaving with unsaved answers asks first.
 */
export function AttemptPaper({ schoolId, quizId, attemptId, attempt, receivedAt, onTimeUp }: Props) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const online = useIsOnline();
  const format = useFormatInstant(usePlaceOfSchool(schoolId)?.timeZone);
  const [drafts, setDrafts] = useState<Record<string, AnswerDraft>>(() => draftsFrom(attempt.questions, attempt.answers));
  const [save, setSave] = useState<{ status: SaveStatus; message?: string | undefined }>({ status: 'idle' });
  const [savedClock, setSavedClock] = useState<ServerClock | null>(null);
  const [now, setNow] = useState(() => performance.now());
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [autosave] = useState(
    () =>
      new Autosave({
        send: (request) => saveAnswers(schoolId, quizId, attemptId, request),
        classify: (error) => classifySaveFailure(error, t('family.quizzes.attempt.save.failed')),
        newOpId: randomUUID,
        onStatus: (status, message) => setSave({ status, message }),
        onSaved: (saved) => setSavedClock(clockFrom(saved, performance.now())),
        onClosed: () => void queryClient.invalidateQueries({ queryKey: paperKey(schoolId, quizId, attemptId) }),
      }),
  );

  const fromPaper = clockFrom(attempt, receivedAt);
  const clock = savedClock ? newerClock(fromPaper, savedClock) : fromPaper;
  const left = remainingMs(clock, Math.max(now, clock.at));
  const timeUp = left === 0;
  const almostUp = left !== null && left <= LAST_FLUSH_MS;
  const warning = warningFor(left);
  const locked = timeUp || save.status === 'closed';
  const timed = clock.deadline !== null;
  const answered = attempt.questions.filter((question) => isAnswered(drafts[question.id])).length;
  const saveLabel = SAVE_STATUS_LABEL[save.status];
  const saveText = save.status === 'failed' && save.message ? save.message : saveLabel ? t(saveLabel) : null;
  const saveTrouble = save.status === 'failed' || save.status === 'retrying';

  useAnnounce(warning ? t(WARNING_LABEL[warning]) : null);
  useAnnounce(saveTrouble ? saveText : null);

  useEffect(() => {
    autosave.resume();
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') {
        autosave.resume();
        setNow(performance.now());
      } else {
        void autosave.flush();
      }
    });
    return () => {
      subscription.remove();
      autosave.suspend();
    };
  }, [autosave]);

  useEffect(() => {
    if (online && autosave.unsaved()) void autosave.flush();
  }, [online, autosave]);

  useEffect(() => {
    if (!timed) return;
    const timer = setInterval(() => setNow(performance.now()), 500);
    return () => clearInterval(timer);
  }, [timed]);

  useEffect(() => {
    if (almostUp) void autosave.flush();
  }, [almostUp, autosave]);

  useEffect(() => {
    onTimeUp(timeUp);
    if (timeUp) void autosave.flush().then(() => queryClient.invalidateQueries({ queryKey: paperKey(schoolId, quizId, attemptId) }));
  }, [timeUp, onTimeUp, autosave, queryClient, schoolId, quizId, attemptId]);

  // Leaving with answers that have not reached the school: send them first; if that fails, say what happens to them.
  const [guard, setGuard] = useState(true);
  usePreventRemove(guard && !locked && hasUnsaved(save.status), ({ repeat }) => {
    const leave = () => {
      setGuard(false);
      repeat();
    };
    void autosave.flush().then((saved) => {
      if (saved) {
        leave();
        return;
      }
      Alert.alert(t('family.quizzes.attempt.unsavedTitle'), t('mobile.quizzes.attempt.leaveBody'), [
        { text: t('mobile.quizzes.attempt.stay'), style: 'cancel' },
        { text: t('mobile.quizzes.attempt.leave'), style: 'destructive', onPress: leave },
      ]);
    });
  });

  function change(questionId: string, draft: AnswerDraft) {
    const before = drafts[questionId];
    setDrafts((previous) => ({ ...previous, [questionId]: draft }));
    const entry = entryFor(questionId, draft);
    // Nothing is sent while the answer stays the same (a half-typed number, for example).
    if (!before || JSON.stringify(entryFor(questionId, before)) !== JSON.stringify(entry)) autosave.set(entry);
  }

  async function handIn(savedOnly: boolean) {
    setSubmitting(true);
    setSubmitError(null);
    try {
      if (!savedOnly && !(await autosave.flush())) {
        Alert.alert(t('family.quizzes.attempt.unsavedTitle'), t('family.quizzes.attempt.unsavedBody'), [
          { text: t('common.cancel'), style: 'cancel' },
          { text: t('family.quizzes.attempt.submitSaved'), style: 'destructive', onPress: () => void handIn(true) },
        ]);
        return;
      }
      const result = await submitAttempt(schoolId, quizId, attemptId);
      setGuard(false);
      queryClient.setQueryData(paperKey(schoolId, quizId, attemptId), received(result));
      void queryClient.invalidateQueries({ queryKey: cardsKey(schoolId) });
    } catch (failure) {
      setSubmitError(isOfflineError(failure) ? t('mobile.quizzes.offline.submit') : (problemOf(failure)?.detail ?? t('family.quizzes.attempt.submitFailed')));
      void queryClient.invalidateQueries({ queryKey: paperKey(schoolId, quizId, attemptId) });
    } finally {
      setSubmitting(false);
    }
  }

  function confirmHandIn() {
    setSubmitError(null);
    const unanswered = attempt.questions.length - answered;
    const body = unanswered > 0 ? `${t('family.quizzes.attempt.unanswered', { count: unanswered })} ${t('family.quizzes.attempt.submitBody')}` : t('family.quizzes.attempt.submitBody');
    Alert.alert(t('family.quizzes.attempt.submitTitle'), body, [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('family.quizzes.attempt.submit'), onPress: () => void handIn(false) },
    ]);
  }

  return (
    <KeyboardAvoidingView style={{ flex: 1 }} behavior={Platform.OS === 'ios' ? 'padding' : undefined} keyboardVerticalOffset={Platform.OS === 'ios' ? 96 : 0}>
      {/* The time, how much is answered and whether it is saved stay in view while the paper scrolls. */}
      <View style={{ gap: spacing[1], paddingHorizontal: SCREEN_INSET, paddingVertical: spacing[3], borderBottomWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
        <Text variant="heading" accessibilityRole="timer" tone={left !== null && left <= 60_000 ? 'destructive' : 'default'}>
          {left === null ? t('family.quizzes.attempt.noLimit') : t('family.quizzes.attempt.timeLeft', { time: formatRemaining(left) })}
        </Text>
        <Text variant="caption">{t('family.quizzes.attempt.answered', { count: answered, total: attempt.questions.length })}</Text>
        {saveText ? (
          <Text variant="caption" tone={saveTrouble ? 'destructive' : 'muted'} accessibilityLiveRegion="polite">
            {saveText}
          </Text>
        ) : null}
        {!online ? (
          <Text variant="caption" tone="destructive" accessibilityLiveRegion="polite">
            {t('mobile.quizzes.attempt.offline')}
          </Text>
        ) : null}
      </View>
      <ScrollView style={{ flex: 1 }} keyboardShouldPersistTaps="handled" contentContainerStyle={{ padding: spacing[5], paddingHorizontal: SCREEN_INSET, gap: spacing[4] }}>
        <View style={{ gap: spacing[1] }}>
          <Text variant="title">{attempt.title}</Text>
          <Text variant="caption">
            {[t('family.quizzes.attempt.attemptNumber', { number: attempt.attemptNumber }), attempt.deadlineAt ? t('family.quizzes.attempt.ends', { time: format(attempt.deadlineAt) }) : null].filter(Boolean).join(' · ')}
          </Text>
        </View>
        {attempt.instructions ? <Text>{attempt.instructions}</Text> : null}
        {timeUp ? (
          <Notice tone="danger" title={t('family.quizzes.attempt.warning.up')} />
        ) : null}
        {attempt.questions.map((question, index) => (
          <Card key={question.id}>
            <Text variant="caption">
              {`${t('family.quizzes.attempt.question', { number: index + 1, total: attempt.questions.length })} · ${t('family.quizzes.attempt.points', { points: String(question.points) })}`}
            </Text>
            <Text variant="label">{question.prompt}</Text>
            <QuestionInput question={question} draft={drafts[question.id] ?? { answer: {} }} disabled={locked || submitting} onChange={(draft) => change(question.id, draft)} />
          </Card>
        ))}
        {submitError ? (
          <Notice tone="danger" accessibilityLiveRegion="polite">
            {submitError}
          </Notice>
        ) : null}
        <Button label={t('family.quizzes.attempt.submit')} loading={submitting} disabled={locked} onPress={confirmHandIn} />
      </ScrollView>
    </KeyboardAvoidingView>
  );
}
