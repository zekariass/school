import { activateKeepAwakeAsync, deactivateKeepAwake } from 'expo-keep-awake';
import { router, usePreventRemove } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, Alert, AppState, KeyboardAvoidingView, Platform, Pressable, ScrollView, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { problemOf } from '@/lib/api-error';
import { classifySaveFailure, isAccessCodeInvalid, isAttemptChanged, isAttemptClosed, isDeviceChanged, isExamGone, isUnconfirmed, ownPage, retryAfterSeconds } from '@/lib/exams/errors';
import { SequencedAutosave, type SaveStatus } from '@/lib/exams/autosave';
import {
  EXAM_WARNING_LABEL,
  ENDING_POLL_MS,
  LAST_FLUSH_MS,
  SAVE_STATUS_LABEL,
  answeredTotal,
  endAfterRefusal,
  endOfSession,
  firstNumberOfPage,
  followSchool,
  hasUnsaved,
  minutesLeft,
  pagesHolding,
  schoolAnswers,
  segmentsFor,
  serverNowMs,
  type ExamEndReason,
} from '@/lib/exams/model';
import { fetchExamPage, reportExamSignals, saveExamAnswers, startExam, submitExam } from '@/lib/exams/requests';
import { SignalOutbox, connectionSignal, focusSignal } from '@/lib/exams/signals';
import type { ExamPage, ExamSession } from '@/lib/exams/types';
import { useIsOnline } from '@/lib/moderation/queries';
import { draftFrom, entryFor, isAnswered, type AnswerDraft } from '@/lib/quizzes/answers';
import { advanceClock, clockFrom, formatRemaining, remainingMs, warningFor, type ServerClock } from '@/lib/quizzes/clock';
import { isOfflineError } from '@/lib/quizzes/errors';
import { QuestionInput } from '@/components/quizzes/question-input';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Text, TextField } from '../ui';
import { SCREEN_INSET } from '@/lib/theme/layout';

export interface ExamEnd {
  reason: ExamEndReason;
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
  // The last trouble of saving, kept until a save succeeds: a screen reader hears it once, not at every retry or save.
  const [trouble, setTrouble] = useState<{ status: SaveStatus; message?: string | undefined } | null>(null);
  const [replacedNotice, setReplacedNotice] = useState(false);
  const [clock, setClock] = useState<ServerClock>(() => clockFrom(session, receivedAt));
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
  // Raised by a hold and by a take-back: a page read that started before is ignored when it arrives.
  const generation = useRef(0);
  const submittingRef = useRef(false);
  /** A hand in got no definitive answer: it may have arrived. */
  const handInTried = useRef(false);
  const asking = useRef(false);
  /** How often an answer typed here has given way to the school's copy after a save. */
  const timesReplaced = useRef(0);
  /** The time is nearly or entirely over: nothing may wait for a retry any more. */
  const urgent = useRef(false);

  /** Every answer of the API brings its time and the deadline; the countdown never gains time from a slow one. */
  const syncClock = useCallback((value: { serverTime: string; deadlineAt?: string | undefined }) => {
    const next = clockFrom({ serverTime: value.serverTime, ...(value.deadlineAt ? { deadlineAt: value.deadlineAt } : {}) }, performance.now());
    setClock((previous) => advanceClock(previous, next));
  }, []);

  const finish = useCallback(
    (end: ExamEnd) => {
      if (ended.current) return;
      ended.current = true;
      setGuard(false);
      onEnded(end);
    },
    [onEnded],
  );

  // Filled once the saver and the signal outbox exist: they send nothing more for an attempt that is not this screen's.
  const stopSending = useRef(() => {});
  const attemptChanged = useCallback(() => {
    if (ended.current) return;
    stopSending.current();
    finish({ reason: 'changed' });
  }, [finish]);

  /** A page of the paper, only ever of this run's attempt. */
  const readPage = useCallback(
    async (index: number) => {
      try {
        return ownPage(await fetchExamPage(schoolId, sittingId, deviceKey, index), session.attemptId);
      } catch (failure) {
        if (isAttemptChanged(failure)) attemptChanged();
        throw failure;
      }
    },
    [schoolId, sittingId, deviceKey, session.attemptId, attemptChanged],
  );

  /** The answer to a hand in, only ever believed for this run's attempt. */
  const finishWith = useCallback(
    (result: ExamSession) => {
      if (result.attemptId !== session.attemptId) attemptChanged();
      else finish({ reason: endOfSession(result) });
    },
    [session.attemptId, attemptChanged, finish],
  );

  const timeIsUp = useCallback(() => (clockRef.current ? remainingMs(clockRef.current, performance.now()) === 0 : false), []);

  /**
   * The API takes no more answers (or the exam is gone), seen by a save, a page read or a signal of time. While the student is
   * handing in, the hand in tells what happened. After a hand in that could not be confirmed, ask the API again (handing in a
   * finished attempt changes nothing), so that a student who did hand in never reads that the time ran out.
   */
  const attemptOver = useCallback(
    (unavailable: boolean) => {
      if (ended.current || submittingRef.current || asking.current) return;
      if (!unavailable && handInTried.current) {
        asking.current = true;
        submitExam(schoolId, sittingId, deviceKey, session.attemptId)
          .then(finishWith, (failure: unknown) => {
            if (isAttemptChanged(failure)) attemptChanged();
            else finish({ reason: endAfterRefusal(false, timeIsUp()) });
          })
          .finally(() => {
            asking.current = false;
          });
        return;
      }
      finish({ reason: endAfterRefusal(unavailable, timeIsUp()) });
    },
    [schoolId, sittingId, deviceKey, session.attemptId, finish, finishWith, attemptChanged, timeIsUp],
  );

  const [autosave] = useState(
    () =>
      new SequencedAutosave({
        lastSequence: session.lastSequence,
        timeLeftMs: () => (clockRef.current ? remainingMs(clockRef.current, performance.now()) : null),
        send: (request) => saveExamAnswers(schoolId, sittingId, deviceKey, session.attemptId, request.sequence, request.answers),
        classify: (error) => classifySaveFailure(error, t('family.quizzes.attempt.save.failed')),
        onStatus: (status, message) => {
          setSave({ status, message });
          if (status === 'retrying' || status === 'failed' || status === 'device') setTrouble({ status, message });
          else if (status === 'saved' || status === 'idle') setTrouble(null);
        },
        onSaved: (saved) => syncClock(saved),
        onClosed: (unavailable) => attemptOver(unavailable),
        onDeviceChanged: () => {
          generation.current += 1;
          setHeld((previous) => previous ?? {});
        },
        onAttemptChanged: () => attemptChanged(),
        read: async (questionIds) => schoolAnswers(await Promise.all(pagesHolding(pagesRef.current, questionIds).map(readPage))),
        onChecked: (school, replaced) => {
          const types = new Map(Object.values(pagesRef.current).flatMap((loaded) => loaded.questions.map((question) => [question.id, question.type] as const)));
          setDrafts((previous) => followSchool(previous, types, school));
          if (replaced.length > 0) {
            timesReplaced.current += 1;
            setReplacedNotice(true);
          }
        },
      }),
  );

  const [signals] = useState(
    () =>
      new SignalOutbox({
        send: (batch) =>
          reportExamSignals(schoolId, sittingId, deviceKey, session.attemptId, batch).catch((failure: unknown) => {
            if (isAttemptChanged(failure)) attemptChanged();
            throw failure;
          }),
        classify: (error) => (isAttemptChanged(error) || isAttemptClosed(error) || isDeviceChanged(error) || isExamGone(error) ? 'drop' : 'retry'),
        // The server's time as far as we know it: the phone's own date is never read.
        now: () => new Date(clockRef.current ? serverNowMs(clockRef.current, performance.now()) : Date.parse(session.serverTime)).toISOString(),
      }),
  );

  clockRef.current = clock;
  stopSending.current = () => {
    autosave.discard();
    signals.discard();
  };
  const left = remainingMs(clock, Math.max(now, clock.at));
  const timeUp = left === 0;
  const almostUp = left !== null && left <= LAST_FLUSH_MS;
  urgent.current = almostUp;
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
  const troubleLabel = trouble ? SAVE_STATUS_LABEL[trouble.status] : null;
  const troubleText = trouble?.status === 'failed' && trouble.message ? trouble.message : troubleLabel ? t(troubleLabel) : null;
  const pageErrorText = failed ? (isOfflineError(failed.error) ? t('mobile.exams.run.pageOffline') : (problemOf(failed.error)?.detail ?? t('mobile.exams.run.pageFailed'))) : null;

  useAnnounce(warning ? t(EXAM_WARNING_LABEL[warning]) : null);
  useAnnounce(troubleText);
  useAnnounce(t('mobile.exams.run.page', { number: page + 1, total: session.pageCount }));
  useAnnounce(online ? null : t('mobile.exams.run.offline'));
  useAnnounce(pageErrorText);
  useAnnounce(submitError);
  useAnnounce(replacedNotice ? t('mobile.exams.run.keptOther') : null);

  /** Another device holds the attempt: nothing is sent from here until it is taken back. */
  const holdAttempt = useCallback(
    (detail: string | undefined) => {
      generation.current += 1;
      autosave.hold();
      setHeld((previous) => previous ?? { detail });
    },
    [autosave],
  );

  /** What a page showed goes into the drafts (what was typed here and not read yet is newer) and into the saver's memory. */
  const showPage = useCallback(
    (index: number, loaded: ExamPage) => {
      const saved = new Map(loaded.answers.map((entry) => [entry.questionId, entry.answer]));
      const fresh = Object.fromEntries(loaded.questions.map((question) => [question.id, draftFrom(question.type, saved.get(question.id))]));
      autosave.noteRead(Object.keys(fresh), loaded.answers);
      setDrafts((previous) => ({ ...fresh, ...previous }));
      setInitial((previous) => ({ ...Object.fromEntries(Object.entries(fresh).map(([id, draft]) => [id, isAnswered(draft)])), ...previous }));
      setPages((previous) => ({ ...previous, [index]: loaded }));
    },
    [autosave],
  );

  // --- the pages ---------------------------------------------------------------------------------------------------------

  // A page that was not read yet is asked for; one already here is not asked again.
  useEffect(() => {
    if (held !== null || pagesRef.current[page] || ended.current) return;
    const started = generation.current;
    readPage(page).then(
      (loaded) => {
        if (ended.current || started !== generation.current) return;
        showPage(page, loaded);
        syncClock(loaded);
      },
      (failure: unknown) => {
        if (started !== generation.current) return;
        if (isAttemptClosed(failure) || isExamGone(failure)) attemptOver(isExamGone(failure));
        else if (isDeviceChanged(failure)) holdAttempt(problemOf(failure)?.detail);
        else setPageError({ page, error: failure });
      },
    );
  }, [page, held, retry, readPage, showPage, syncClock, attemptOver, holdAttempt]);

  // --- the clock, the saving, the signals --------------------------------------------------------------------------------

  // The monotonic clock may stand still while the phone sleeps, so after a return the server's time is read afresh (a page
  // read, whose content is not used here).
  const resync = useCallback(() => {
    if (ended.current) return;
    const started = generation.current;
    readPage(pageRef.current).then(
      (loaded) => syncClock(loaded),
      (failure: unknown) => {
        if (started !== generation.current) return;
        if (isAttemptClosed(failure) || isExamGone(failure)) attemptOver(isExamGone(failure));
        else if (isDeviceChanged(failure)) holdAttempt(problemOf(failure)?.detail);
      },
    );
  }, [readPage, syncClock, attemptOver, holdAttempt]);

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
      // Near or past the deadline a pending retry is not waited for: only the grace is left.
      if (autosave.unsaved()) void autosave.flush({ now: urgent.current });
      resync();
    }
  }, [online, autosave, signals, resync]);

  useEffect(() => {
    const timer = setInterval(() => setNow(performance.now()), 500);
    return () => clearInterval(timer);
  }, []);

  useEffect(() => {
    if (almostUp) void autosave.flush({ now: true });
  }, [almostUp, autosave]);

  // Time is up by the server's clock: send what waits, then ask the API (it ends the attempt) until it has.
  useEffect(() => {
    if (!timeUp || held !== null) return;
    let busy = false;
    const probe = async () => {
      if (busy || ended.current || submittingRef.current) return;
      busy = true;
      const started = generation.current;
      try {
        await autosave.flush({ now: true });
        if (ended.current) return;
        const loaded = await readPage(page);
        syncClock(loaded);
      } catch (failure) {
        if (started !== generation.current) return;
        if (isAttemptClosed(failure) || isExamGone(failure)) attemptOver(isExamGone(failure));
        else if (isDeviceChanged(failure)) holdAttempt(problemOf(failure)?.detail);
      } finally {
        busy = false;
      }
    };
    void probe();
    const timer = setInterval(() => void probe(), ENDING_POLL_MS);
    return () => clearInterval(timer);
  }, [timeUp, held, autosave, readPage, page, syncClock, attemptOver, holdAttempt]);

  // --- leaving -----------------------------------------------------------------------------------------------------------

  usePreventRemove(guard && !ended.current, ({ repeat }) => {
    const leave = () => {
      setGuard(false);
      // One last try; what could not be sent is dropped (the student was told), so nothing sends itself after they are gone.
      void autosave.flush({ now: true }).finally(() => {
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
    setReplacedNotice(false);
    const before = drafts[questionId];
    setDrafts((previous) => ({ ...previous, [questionId]: draft }));
    const entry = entryFor(questionId, draft);
    // Nothing is sent while the answer stays the same (a half-typed number, for example).
    if (!before || JSON.stringify(entryFor(questionId, before)) !== JSON.stringify(entry)) autosave.set(entry);
  }

  async function handIn(savedOnly: boolean) {
    setSubmitting(true);
    setSubmitError(null);
    // From here the hand in alone says how the attempt ended: a save refused as "closed" meanwhile is not a verdict.
    submittingRef.current = true;
    let handing = false;
    const replacedBefore = timesReplaced.current;
    try {
      // A saver that found the attempt closed has nothing to send: the hand in below asks the API what happened.
      if (!savedOnly && !(await autosave.flush({ now: true })) && !autosave.isClosed()) {
        if (ended.current) return;
        Alert.alert(t('family.quizzes.attempt.unsavedTitle'), t('family.quizzes.attempt.unsavedBody'), [
          { text: t('common.cancel'), style: 'cancel' },
          { text: t('family.quizzes.attempt.submitSaved'), style: 'destructive', onPress: () => void handIn(true) },
        ]);
        return;
      }
      // An answer has just given way to the school's copy: the student looks first, and hands in again.
      if (timesReplaced.current !== replacedBefore) {
        Alert.alert(t('mobile.exams.run.keptOther'));
        return;
      }
      autosave.hold();
      handing = true;
      await autosave.settle();
      finishWith(await submitExam(schoolId, sittingId, deviceKey, session.attemptId));
    } catch (failure) {
      if (isAttemptChanged(failure)) {
        attemptChanged();
      } else if (isAttemptClosed(failure) || isExamGone(failure)) {
        finish({ reason: endAfterRefusal(isExamGone(failure), timeIsUp()) });
      } else if (isDeviceChanged(failure)) {
        handing = false; // the saver stays held until the attempt is taken back
        holdAttempt(problemOf(failure)?.detail);
      } else if (isUnconfirmed(failure)) {
        handInTried.current = true;
        setSubmitError(t('mobile.exams.run.submitUnconfirmed'));
      } else {
        setSubmitError(problemOf(failure)?.detail ?? t('mobile.exams.run.submitFailed'));
      }
    } finally {
      submittingRef.current = false;
      if (handing && !ended.current) autosave.release();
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
    setReplacedNotice(false);
    setPage(index);
  }

  return (
    <KeyboardAvoidingView style={{ flex: 1 }} behavior={Platform.OS === 'ios' ? 'padding' : undefined} keyboardVerticalOffset={Platform.OS === 'ios' ? insets.top : 0}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], paddingHorizontal: SCREEN_INSET, paddingVertical: spacing[3], borderBottomWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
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

      <ScrollView key={page} style={{ flex: 1 }} keyboardShouldPersistTaps="handled" contentContainerStyle={{ padding: spacing[5], paddingHorizontal: SCREEN_INSET, gap: spacing[4] }}>
        <Text variant="caption">{t('family.quizzes.attempt.answered', { count: answered, total })}</Text>
        {page === 0 && session.instructions ? <Text>{session.instructions}</Text> : null}
        {!online ? (
          <Card>
            <Text variant="label" tone="destructive" accessibilityLiveRegion="polite">
              {t('mobile.exams.run.offline')}
            </Text>
          </Card>
        ) : null}
        {replacedNotice ? (
          <Card>
            <Text variant="label" accessibilityLiveRegion="polite">
              {t('mobile.exams.run.keptOther')}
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
              // Nothing may go out between the new start and the comparison below.
              autosave.hold();
              await autosave.settle();
              const restarted = await startExam(schoolId, sittingId, deviceKey, code, session.attemptId).catch((failure: unknown) => {
                if (isAttemptChanged(failure)) attemptChanged();
                throw failure;
              });
              if (restarted.attemptId !== session.attemptId) {
                attemptChanged();
                return;
              }
              syncClock(restarted);
              // The other device may have answered meanwhile: look at the school's answers before sending any of ours. A read
              // that fails leaves everything held here, and the student tries again.
              const again: [number, ExamPage][] = [];
              for (const index of pagesHolding(pagesRef.current, autosave.unsavedQuestionIds())) {
                again.push([index, await readPage(index)]);
              }
              const school = schoolAnswers(again.map(([, loaded]) => loaded));
              generation.current += 1;
              const replaced = autosave.reopen(restarted.lastSequence, school);
              const kept = new Set(autosave.unsavedQuestionIds());
              // Everything shown from here on is the school's, except what still waits to be sent.
              setDrafts((previous) => Object.fromEntries(Object.entries(previous).filter(([id]) => kept.has(id))));
              setInitial({});
              setPages({});
              setPageError(null);
              setBaseline(restarted.answeredCount);
              for (const [index, loaded] of again) showPage(index, loaded);
              setReplacedNotice(replaced.length > 0);
              setHeld(null);
            }}
            onClosed={attemptOver}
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
              {pageErrorText}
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

      <View style={{ gap: spacing[2], paddingHorizontal: SCREEN_INSET, paddingVertical: spacing[3], borderTopWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
        {saveText ? (
          <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: spacing[1] }}>
            <SymbolView
              name={{ ios: saveTrouble ? 'exclamationmark.triangle' : 'icloud', android: saveTrouble ? 'warning' : 'cloud_done', web: 'cloud_done' } as SymbolViewProps['name']}
              size={14}
              tintColor={saveTrouble ? colors.destructive : colors.mutedForeground}
            />
            <Text variant="caption" tone={saveTrouble ? 'destructive' : 'muted'} accessibilityLiveRegion={saveTrouble ? 'polite' : 'none'}>
              {saveText}
            </Text>
          </View>
        ) : null}
        {save.status === 'failed' ? <Button variant="ghost" label={t('mobile.exams.run.saveAgain')} onPress={() => void autosave.flush({ now: true })} /> : null}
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
  onClosed: (unavailable: boolean) => void;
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
  useAnnounce(`${t('mobile.exams.run.deviceHeldTitle')}. ${detail ?? t('mobile.exams.run.deviceHeldBody')}`);
  useAnnounce(error);

  async function takeBack() {
    setBusy(true);
    setError(null);
    try {
      await onTakeBack(code.trim() || undefined);
    } catch (failure) {
      const wait = retryAfterSeconds(failure);
      if (isAttemptClosed(failure) || isExamGone(failure)) onClosed(isExamGone(failure));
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
