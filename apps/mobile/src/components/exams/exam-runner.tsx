import { activateKeepAwakeAsync, deactivateKeepAwake } from 'expo-keep-awake';
import { router, usePreventRemove } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, Alert, AppState, KeyboardAvoidingView, Platform, Pressable, ScrollView, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { problemOf } from '@/lib/api-error';
import { classifySaveFailure, isAccessCodeInvalid, isAttemptClosed, isDeviceChanged, isExamGone, retryAfterSeconds } from '@/lib/exams/errors';
import { SequencedAutosave, type SaveStatus } from '@/lib/exams/autosave';
import {
  EXAM_WARNING_LABEL,
  ENDING_POLL_MS,
  LAST_FLUSH_MS,
  SAVE_STATUS_LABEL,
  answeredTotal,
  firstNumberOfPage,
  hasUnsaved,
  minutesLeft,
  segmentsFor,
  serverNowMs,
} from '@/lib/exams/model';
import { fetchExamPage, reportExamSignals, saveExamAnswers, startExam, submitExam } from '@/lib/exams/requests';
import { SignalOutbox, connectionSignal, focusSignal } from '@/lib/exams/signals';
import type { ExamPage, ExamSession } from '@/lib/exams/types';
import { useIsOnline } from '@/lib/moderation/queries';
import { draftFrom, entryFor, isAnswered, type AnswerDraft } from '@/lib/quizzes/answers';
import { clockFrom, formatRemaining, newerClock, remainingMs, warningFor, type ServerClock } from '@/lib/quizzes/clock';
import { isOfflineError } from '@/lib/quizzes/errors';
import { QuestionInput } from '@/components/quizzes/question-input';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Text, TextField } from '../ui';

export interface ExamEnd {
  reason: 'submitted' | 'closed';
  submittedAt?: string | undefined;
  autoSubmitted?: boolean | undefined;
}

interface Props {
  schoolId: string;
  sittingId: string;
  deviceKey: string;
  session: ExamSession;
  /** The monotonic clock when `session` arrived. */
  receivedAt: number;
  accessCodeRequired: boolean;
  onEnded: (end: ExamEnd) => void;
}

/**
 * The paper of a running exam, one page at a time (the API's paging). Calm on purpose: a time chip, a progress bar, the page's
 * questions and "answer saved", no scores, rewards or sounds.
 *
 * What the student answers lives in this component and in the saver, and goes to the API only: never to the phone's storage, a
 * route, a log or a query. The countdown comes from the server's `serverTime` and `deadlineAt` plus the monotonic clock; the
 * phone's date is never read. Leaving this screen drops the paper (the attempt and its clock go on at the school).
 */
export function ExamRunner({ schoolId, sittingId, deviceKey, session, receivedAt, accessCodeRequired, onEnded }: Props) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const online = useIsOnline();
  // The stack header is hidden while the exam runs: only the safe area is above this screen.
  const insets = useSafeAreaInsets();
  const [page, setPage] = useState(0);
  const [pages, setPages] = useState<Record<number, ExamPage>>({});
  const [drafts, setDrafts] = useState<Record<string, AnswerDraft>>({});
  const [initial, setInitial] = useState<Record<string, boolean>>({});
  const [pageError, setPageError] = useState<{ page: number; error: unknown } | null>(null);
  const [save, setSave] = useState<{ status: SaveStatus; message?: string | undefined }>({ status: 'idle' });
  const [savedClock, setSavedClock] = useState<ServerClock | null>(null);
  const [now, setNow] = useState(() => performance.now());
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [held, setHeld] = useState<{ detail?: string | undefined } | null>(null);
  const [guard, setGuard] = useState(true);
  const [baseline, setBaseline] = useState(session.answeredCount);
  const [retry, setRetry] = useState(0);

  const ended = useRef(false);
  const clockRef = useRef<ServerClock | null>(null);
  const pagesRef = useRef(pages);
  pagesRef.current = pages;
  const pageRef = useRef(page);
  pageRef.current = page;

  const finish = useCallback(
    (end: ExamEnd) => {
      if (ended.current) return;
      ended.current = true;
      setGuard(false);
      onEnded(end);
    },
    [onEnded],
  );

  const [autosave] = useState(
    () =>
      new SequencedAutosave({
        lastSequence: session.lastSequence,
        send: (request) => saveExamAnswers(schoolId, sittingId, deviceKey, request.sequence, request.answers),
        classify: (error) => classifySaveFailure(error, t('family.quizzes.attempt.save.failed')),
        onStatus: (status, message) => setSave({ status, message }),
        onSaved: (saved) => setSavedClock(clockFrom({ serverTime: saved.serverTime, ...(saved.deadlineAt ? { deadlineAt: saved.deadlineAt } : {}) }, performance.now())),
        onClosed: () => finish({ reason: 'closed' }),
        onDeviceChanged: () => setHeld((previous) => previous ?? {}),
      }),
  );

  const [signals] = useState(
    () =>
      new SignalOutbox({
        send: (batch) => reportExamSignals(schoolId, sittingId, deviceKey, batch),
        classify: (error) => (isAttemptClosed(error) || isDeviceChanged(error) || isExamGone(error) ? 'drop' : 'retry'),
        // The server's time as far as we know it: the phone's own date is never read.
        now: () => new Date(clockRef.current ? serverNowMs(clockRef.current, performance.now()) : Date.parse(session.serverTime)).toISOString(),
      }),
  );

  const fromSession = clockFrom(session, receivedAt);
  const clock = savedClock ? newerClock(fromSession, savedClock) : fromSession;
  clockRef.current = clock;
  const left = remainingMs(clock, Math.max(now, clock.at));
  const timeUp = left === 0;
  const almostUp = left !== null && left <= LAST_FLUSH_MS;
  const warning = warningFor(left);
  const locked = timeUp || held !== null;

  const total = session.questionCount;
  const answered = answeredTotal(baseline, initial, drafts, total);
  const current = pages[page];
  const failed = pageError?.page === page ? pageError : null;
  const lastPage = page >= session.pageCount - 1;
  const saveLabel = SAVE_STATUS_LABEL[save.status];
  const saveText = save.status === 'failed' && save.message ? save.message : saveLabel ? t(saveLabel) : null;
  const saveTrouble = save.status === 'failed' || save.status === 'retrying' || save.status === 'device';

  useAnnounce(warning ? t(EXAM_WARNING_LABEL[warning]) : null);
  useAnnounce(saveTrouble ? saveText : null);
  useAnnounce(t('mobile.exams.run.page', { number: page + 1, total: session.pageCount }));

  // --- the pages ---------------------------------------------------------------------------------------------------------

  // A page that was not read yet is asked for; one already here is not asked again.
  useEffect(() => {
    if (held !== null || pagesRef.current[page] || ended.current) return;
    fetchExamPage(schoolId, sittingId, deviceKey, page).then(
      (loaded) => {
        if (ended.current) return;
        const saved = new Map(loaded.answers.map((entry) => [entry.questionId, entry.answer]));
        const fresh = Object.fromEntries(loaded.questions.map((question) => [question.id, draftFrom(question.type, saved.get(question.id))]));
        // What the student already typed on this phone is newer than what the school has.
        setDrafts((previous) => ({ ...fresh, ...previous }));
        setInitial((previous) => ({ ...Object.fromEntries(Object.entries(fresh).map(([id, draft]) => [id, isAnswered(draft)])), ...previous }));
        setPages((previous) => ({ ...previous, [page]: loaded }));
        setSavedClock(clockFrom({ serverTime: loaded.serverTime, ...(loaded.deadlineAt ? { deadlineAt: loaded.deadlineAt } : {}) }, performance.now()));
      },
      (failure: unknown) => {
        if (isAttemptClosed(failure) || isExamGone(failure)) finish({ reason: 'closed' });
        else if (isDeviceChanged(failure)) setHeld({ detail: problemOf(failure)?.detail });
        else setPageError({ page, error: failure });
      },
    );
  }, [page, held, retry, schoolId, sittingId, deviceKey, finish]);

  // --- the clock, the saving, the signals --------------------------------------------------------------------------------

  // The monotonic clock may stand still while the phone sleeps, so after a return the server's time is read afresh (a page
  // read, whose content is not used here).
  const resync = useCallback(() => {
    if (ended.current) return;
    fetchExamPage(schoolId, sittingId, deviceKey, pageRef.current).then(
      (loaded) => setSavedClock(clockFrom({ serverTime: loaded.serverTime, ...(loaded.deadlineAt ? { deadlineAt: loaded.deadlineAt } : {}) }, performance.now())),
      (failure: unknown) => {
        if (isAttemptClosed(failure) || isExamGone(failure)) finish({ reason: 'closed' });
        else if (isDeviceChanged(failure)) setHeld({ detail: problemOf(failure)?.detail });
      },
    );
  }, [schoolId, sittingId, deviceKey, finish]);

  useEffect(() => {
    void activateKeepAwakeAsync('exam');
    return () => {
      void deactivateKeepAwake('exam');
    };
  }, []);

  useEffect(() => {
    autosave.resume();
    let previous = AppState.currentState;
    const subscription = AppState.addEventListener('change', (state) => {
      const signal = focusSignal(previous, state);
      previous = state;
      if (signal) signals.note(signal);
      if (state === 'active') {
        autosave.resume();
        setNow(performance.now());
        resync();
      } else {
        void autosave.flush();
      }
    });
    return () => {
      subscription.remove();
      if (ended.current) autosave.discard();
      else autosave.suspend();
      void signals.stop();
    };
  }, [autosave, signals, resync]);

  // A change of the connection is a signal; coming back also sends what waited.
  const firstOnline = useRef(true);
  useEffect(() => {
    if (firstOnline.current) {
      firstOnline.current = false;
      if (online) return;
    }
    signals.note(connectionSignal(online));
    if (online) {
      void signals.flush();
      if (autosave.unsaved()) void autosave.flush();
      resync();
    }
  }, [online, autosave, signals, resync]);

  useEffect(() => {
    const timer = setInterval(() => setNow(performance.now()), 500);
    return () => clearInterval(timer);
  }, []);

  useEffect(() => {
    if (almostUp) void autosave.flush();
  }, [almostUp, autosave]);

  // Time is up by the server's clock: send what waits, then ask the API (it ends the attempt) until it has.
  useEffect(() => {
    if (!timeUp || held !== null) return;
    let busy = false;
    const probe = async () => {
      if (busy || ended.current) return;
      busy = true;
      try {
        await autosave.flush();
        if (ended.current) return;
        const loaded = await fetchExamPage(schoolId, sittingId, deviceKey, page);
        setSavedClock(clockFrom({ serverTime: loaded.serverTime, ...(loaded.deadlineAt ? { deadlineAt: loaded.deadlineAt } : {}) }, performance.now()));
      } catch (failure) {
        if (isAttemptClosed(failure) || isExamGone(failure)) finish({ reason: 'closed' });
        else if (isDeviceChanged(failure)) setHeld({ detail: problemOf(failure)?.detail });
      } finally {
        busy = false;
      }
    };
    void probe();
    const timer = setInterval(() => void probe(), ENDING_POLL_MS);
    return () => clearInterval(timer);
  }, [timeUp, held, autosave, schoolId, sittingId, deviceKey, page, finish]);

  // --- leaving -----------------------------------------------------------------------------------------------------------

  usePreventRemove(guard && !ended.current, ({ repeat }) => {
    const leave = () => {
      setGuard(false);
      // One last try; what could not be sent is dropped (the student was told), so nothing sends itself after they are gone.
      void autosave.flush().finally(() => {
        autosave.discard();
        repeat();
      });
    };
    Alert.alert(t('mobile.exams.run.leaveTitle'), hasUnsaved(save.status) ? t('mobile.exams.run.leaveUnsaved') : t('mobile.exams.run.leaveBody'), [
      { text: t('mobile.quizzes.attempt.stay'), style: 'cancel' },
      { text: t('mobile.quizzes.attempt.leave'), style: 'destructive', onPress: leave },
    ]);
  });

  // --- answering and handing in ------------------------------------------------------------------------------------------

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
        if (ended.current) return;
        Alert.alert(t('family.quizzes.attempt.unsavedTitle'), t('family.quizzes.attempt.unsavedBody'), [
          { text: t('common.cancel'), style: 'cancel' },
          { text: t('family.quizzes.attempt.submitSaved'), style: 'destructive', onPress: () => void handIn(true) },
        ]);
        return;
      }
      const result = await submitExam(schoolId, sittingId, deviceKey);
      finish({ reason: 'submitted', submittedAt: result.submittedAt, autoSubmitted: result.autoSubmitted === true });
    } catch (failure) {
      if (isAttemptClosed(failure) || isExamGone(failure)) finish({ reason: 'closed' });
      else if (isDeviceChanged(failure)) setHeld({ detail: problemOf(failure)?.detail });
      else setSubmitError(isOfflineError(failure) ? t('mobile.exams.run.offlineSubmit') : (problemOf(failure)?.detail ?? t('mobile.exams.run.submitFailed')));
    } finally {
      setSubmitting(false);
    }
  }

  function confirmHandIn() {
    setSubmitError(null);
    const unanswered = total - answered;
    const body = unanswered > 0 ? `${t('family.quizzes.attempt.unanswered', { count: unanswered })} ${t('family.quizzes.attempt.submitBody')}` : t('family.quizzes.attempt.submitBody');
    Alert.alert(t('mobile.exams.run.submitTitle'), body, [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('family.quizzes.attempt.submit'), onPress: () => void handIn(false) },
    ]);
  }

  function goTo(index: number) {
    if (index < 0 || index >= session.pageCount) return;
    setPage(index);
  }

  return (
    <KeyboardAvoidingView style={{ flex: 1 }} behavior={Platform.OS === 'ios' ? 'padding' : undefined} keyboardVerticalOffset={Platform.OS === 'ios' ? insets.top : 0}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], paddingHorizontal: spacing[5], paddingVertical: spacing[3], borderBottomWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t('mobile.exams.run.leave')}
          hitSlop={8}
          onPress={() => router.back()}
          style={{ width: minTouchTarget, height: minTouchTarget, borderRadius: minTouchTarget / 2, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.muted }}>
          <SymbolView name={{ ios: 'xmark', android: 'close', web: 'close' } as SymbolViewProps['name']} size={18} tintColor={colors.foreground} />
        </Pressable>
        <View style={{ flex: 1, gap: spacing[1] }}>
          <Text variant="label">{t('mobile.exams.run.page', { number: page + 1, total: session.pageCount })}</Text>
          <Progress pageCount={session.pageCount} page={page} label={t('mobile.exams.run.page', { number: page + 1, total: session.pageCount })} />
        </View>
        <View
          accessible
          accessibilityRole="timer"
          accessibilityLabel={left === null ? t('family.quizzes.attempt.noLimit') : t('mobile.exams.run.timeLeftMinutes', { minutes: minutesLeft(left) })}
          style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[1], paddingHorizontal: spacing[3], minHeight: 36, borderRadius: radii.full, backgroundColor: left !== null && left <= 60_000 ? colors.destructive : colors.muted }}>
          <SymbolView name={{ ios: 'clock', android: 'schedule', web: 'schedule' } as SymbolViewProps['name']} size={16} tintColor={left !== null && left <= 60_000 ? colors.primaryForeground : colors.foreground} />
          <Text variant="label" dense style={{ color: left !== null && left <= 60_000 ? colors.primaryForeground : colors.foreground }}>
            {left === null ? '--:--' : formatRemaining(left)}
          </Text>
        </View>
      </View>

      <ScrollView key={page} style={{ flex: 1 }} keyboardShouldPersistTaps="handled" contentContainerStyle={{ padding: spacing[5], gap: spacing[4] }}>
        <Text variant="caption">{t('family.quizzes.attempt.answered', { count: answered, total })}</Text>
        {page === 0 && session.instructions ? <Text>{session.instructions}</Text> : null}
        {!online ? (
          <Card>
            <Text variant="label" tone="destructive" accessibilityLiveRegion="polite">
              {t('mobile.exams.run.offline')}
            </Text>
          </Card>
        ) : null}
        {timeUp ? (
          <Card>
            <Text variant="label">{t('mobile.exams.run.timeUp')}</Text>
          </Card>
        ) : null}
        {held ? (
          <HeldCard
            detail={held.detail}
            accessCodeRequired={accessCodeRequired}
            onTakeBack={async (code) => {
              const restarted = await startExam(schoolId, sittingId, deviceKey, code);
              setSavedClock(clockFrom(restarted, performance.now()));
              // The other device may have answered meanwhile: read the pages again, keeping only what was not sent from here.
              const unsent = new Set(autosave.unsavedQuestionIds());
              setDrafts((previous) => Object.fromEntries(Object.entries(previous).filter(([id]) => unsent.has(id))));
              setInitial({});
              setPages({});
              setPageError(null);
              setBaseline(restarted.answeredCount);
              autosave.reopen(restarted.lastSequence);
              setHeld(null);
            }}
            onClosed={() => finish({ reason: 'closed' })}
          />
        ) : null}
        {current ? (
          current.questions.map((question, index) => (
            <Card key={question.id}>
              <Text variant="caption">
                {`${t('family.quizzes.attempt.question', { number: firstNumberOfPage(page, session.questionsPerPage) + index, total })} · ${t('family.quizzes.attempt.points', { points: String(question.points) })}`}
              </Text>
              <Text variant="label">{question.prompt}</Text>
              <QuestionInput question={question} draft={drafts[question.id] ?? { answer: {} }} disabled={locked || submitting} onChange={(draft) => change(question.id, draft)} />
            </Card>
          ))
        ) : failed && held === null ? (
          <Card>
            <Text tone="destructive" accessibilityLiveRegion="polite">
              {isOfflineError(failed.error) ? t('mobile.exams.run.pageOffline') : (problemOf(failed.error)?.detail ?? t('mobile.exams.run.pageFailed'))}
            </Text>
            <Button
              variant="ghost"
              label={t('common.retry')}
              onPress={() => {
                setPageError(null);
                setRetry((count) => count + 1);
              }}
            />
          </Card>
        ) : held === null ? (
          <ActivityIndicator color={colors.primary} accessibilityLabel={t('common.loading')} />
        ) : null}
        {submitError ? (
          <Text tone="destructive" accessibilityLiveRegion="polite">
            {submitError}
          </Text>
        ) : null}
      </ScrollView>

      <View style={{ gap: spacing[2], paddingHorizontal: spacing[5], paddingVertical: spacing[3], borderTopWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
        {saveText ? (
          <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: spacing[1] }}>
            <SymbolView
              name={{ ios: saveTrouble ? 'exclamationmark.triangle' : 'icloud', android: saveTrouble ? 'warning' : 'cloud_done', web: 'cloud_done' } as SymbolViewProps['name']}
              size={14}
              tintColor={saveTrouble ? colors.destructive : colors.mutedForeground}
            />
            <Text variant="caption" tone={saveTrouble ? 'destructive' : 'muted'} accessibilityLiveRegion="polite">
              {saveText}
            </Text>
          </View>
        ) : null}
        {save.status === 'failed' ? <Button variant="ghost" label={t('mobile.exams.run.saveAgain')} onPress={() => void autosave.flush()} /> : null}
        <View style={{ flexDirection: 'row', gap: spacing[3] }}>
          {page > 0 ? <Button variant="ghost" fullWidth={false} label={t('mobile.exams.run.previous')} disabled={submitting} onPress={() => goTo(page - 1)} /> : null}
          <View style={{ flex: 1 }}>
            {lastPage ? (
              <Button label={t('family.quizzes.attempt.submit')} loading={submitting} disabled={locked} onPress={confirmHandIn} />
            ) : (
              <Button label={t('mobile.exams.run.next')} disabled={submitting} onPress={() => goTo(page + 1)} />
            )}
          </View>
        </View>
      </View>
    </KeyboardAvoidingView>
  );
}

/** One segment per page (a plain bar beyond a couple of dozen). Decoration: the page number is said in words beside it. */
function Progress({ pageCount, page, label }: { pageCount: number; page: number; label: string }) {
  const { colors, spacing } = useAppTheme();
  const shape = segmentsFor(pageCount, page);
  return (
    <View accessible accessibilityRole="progressbar" accessibilityLabel={label} style={{ flexDirection: 'row', gap: spacing[1], height: 6 }}>
      {shape.kind === 'segments' ? (
        shape.states.map((state, index) => (
          <View key={index} style={{ flex: 1, borderRadius: 3, backgroundColor: state === 'todo' ? colors.muted : colors.primary, opacity: state === 'current' ? 0.6 : 1 }} />
        ))
      ) : (
        <View style={{ flex: 1, borderRadius: 3, backgroundColor: colors.muted, overflow: 'hidden' }}>
          <View style={{ width: `${Math.round(shape.fraction * 100)}%`, height: 6, backgroundColor: colors.primary }} />
        </View>
      )}
    </View>
  );
}

/**
 * Another device holds the attempt. Nothing typed here is lost: it waits in memory. Continuing here asks the API to bind the
 * attempt to this phone again (with the access code when the exam has one); the API's own sentence says everything else.
 */
function HeldCard({
  detail,
  accessCodeRequired,
  onTakeBack,
  onClosed,
}: {
  detail: string | undefined;
  accessCodeRequired: boolean;
  onTakeBack: (code: string | undefined) => Promise<void>;
  onClosed: () => void;
}) {
  const t = useTranslations();
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [until, setUntil] = useState<number | null>(null);
  const [now, setNow] = useState(() => performance.now());
  useEffect(() => {
    if (until === null) return;
    const timer = setInterval(() => setNow(performance.now()), 1000);
    return () => clearInterval(timer);
  }, [until]);
  const cooling = until !== null && now < until;

  async function takeBack() {
    setBusy(true);
    setError(null);
    try {
      await onTakeBack(code.trim() || undefined);
    } catch (failure) {
      const wait = retryAfterSeconds(failure);
      if (isAttemptClosed(failure) || isExamGone(failure)) onClosed();
      else {
        if (wait !== undefined) setUntil(performance.now() + wait * 1000);
        setError(isOfflineError(failure) ? t('mobile.exams.run.pageOffline') : (problemOf(failure)?.detail ?? t('mobile.exams.run.takeBackFailed')));
        if (isAccessCodeInvalid(failure)) setCode('');
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <Card>
      <Text variant="label">{t('mobile.exams.run.deviceHeldTitle')}</Text>
      <Text>{detail ?? t('mobile.exams.run.deviceHeldBody')}</Text>
      {accessCodeRequired ? (
        <TextField
          label={t('mobile.exams.intro.codeLabel')}
          value={code}
          onChangeText={setCode}
          autoCapitalize="characters"
          autoCorrect={false}
          spellCheck={false}
          autoComplete="off"
          importantForAutofill="no"
          maxLength={20}
          editable={!busy}
        />
      ) : null}
      {error ? (
        <Text tone="destructive" accessibilityLiveRegion="polite">
          {error}
        </Text>
      ) : null}
      <Button label={t('mobile.exams.run.takeBack')} loading={busy} disabled={cooling || (accessCodeRequired && code.trim() === '')} onPress={() => void takeBack()} />
    </Card>
  );
}
