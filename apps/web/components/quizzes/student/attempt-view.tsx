"use client";

import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { AlertTriangleIcon, CheckCircle2Icon, ClockIcon, SendIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef, useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { qzk } from "@/lib/quizzes/keys";
import { STUDENT_QUIZZES } from "@/lib/quizzes/paths";
import { draftsFrom, entryFor, isAnswered, type AnswerDraft } from "@/lib/quizzes/student/answers";
import { Autosave, type SaveStatus } from "@/lib/quizzes/student/autosave";
import { clockFrom, formatRemaining, newerClock, remainingMs, warningFor, type ServerClock } from "@/lib/quizzes/student/clock";
import { classifySaveFailure } from "@/lib/quizzes/student/errors";
import { saveAnswers, submitAttempt } from "@/lib/quizzes/student/queries";
import type { PaperAttempt } from "@/lib/quizzes/student/types";
import { cn } from "@/lib/utils";
import { QuestionInput } from "./question-input";
import { usePaper } from "./use-student-quizzes";

/** While time is up and the API has not yet ended the attempt, it is asked again this often. */
const ENDING_POLL_MS = 3000;
/** What is still waiting is sent when this little time is left. */
const LAST_FLUSH_MS = 5000;

interface AttemptProps {
  schoolId: string;
  quizId: string;
  attemptId: string;
}

/** One attempt of the student: the paper while the API says it is in progress, a closing note once it is handed in. */
export function AttemptScreen(props: AttemptProps) {
  const t = useTranslations("family.quizzes.attempt");
  const query = usePaper(props.schoolId, props.quizId, props.attemptId);

  return (
    <div className="flex flex-col gap-4">
      <Link href={STUDENT_QUIZZES} className="inline-flex min-h-11 items-center self-start text-sm font-semibold text-primary hover:underline">
        {t("back")}
      </Link>
      {query.data ? (
        query.data.attempt.status === "IN_PROGRESS" ? (
          <Paper key={props.attemptId} {...props} attempt={query.data.attempt} receivedAt={query.data.receivedAt} />
        ) : (
          <HandedIn attempt={query.data.attempt} />
        )
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : (
        <LoadingRows rows={4} />
      )}
    </div>
  );
}

function HandedIn({ attempt }: { attempt: PaperAttempt }) {
  const t = useTranslations("family.quizzes.attempt");
  const formatInstant = useFormatInstant();
  return (
    <div role="status" className="flex flex-col items-center gap-3 rounded-3xl border bg-card px-6 py-10 text-center" data-testid="quiz-handed-in">
      <CheckCircle2Icon aria-hidden className="size-10 text-primary" />
      <h1 className="text-2xl font-bold break-words">{attempt.title}</h1>
      <p className="font-semibold">{t("handedIn")}</p>
      {attempt.submittedAt ? <p className="text-sm text-muted-foreground">{t("handedInAt", { time: formatInstant(attempt.submittedAt) })}</p> : null}
      {attempt.autoSubmitted ? <p className="text-sm">{t("timeRanOut")}</p> : null}
      <p className="text-sm text-muted-foreground">{t("marksLater")}</p>
    </div>
  );
}

function createAutosave(
  { schoolId, quizId, attemptId }: AttemptProps,
  queryClient: QueryClient,
  fallback: string,
  onStatus: (status: { status: SaveStatus; message?: string }) => void,
  onClock: (clock: ServerClock) => void,
): Autosave {
  return new Autosave({
    send: (request) => saveAnswers(schoolId, quizId, attemptId, request),
    classify: (error) => classifySaveFailure(error, fallback),
    newOpId: newIdempotencyKey,
    onStatus: (status, message) => onStatus({ status, message }),
    onSaved: (saved) => onClock(clockFrom(saved, performance.now())),
    onClosed: () => void queryClient.invalidateQueries({ queryKey: qzk.paper(schoolId, quizId, attemptId) }),
  });
}

/**
 * The paper of a running attempt. What the student writes is kept in this component and sent to the API only (never to
 * storage or the address). The countdown comes from the server's `serverTime` and `deadlineAt`.
 */
export function Paper({ schoolId, quizId, attemptId, attempt, receivedAt }: AttemptProps & { attempt: PaperAttempt; receivedAt: number }) {
  const t = useTranslations("family.quizzes.attempt");
  const queryClient = useQueryClient();
  const formatInstant = useFormatInstant();
  const [drafts, setDrafts] = useState<Record<string, AnswerDraft>>(() => draftsFrom(attempt.questions, attempt.answers));
  const [save, setSave] = useState<{ status: SaveStatus; message?: string }>({ status: "idle" });
  const [savedClock, setSavedClock] = useState<ServerClock | null>(null);
  const [now, setNow] = useState(() => performance.now());
  const [dialog, setDialog] = useState<"confirm" | "unsaved" | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const headings = useRef<Record<string, HTMLElement | null>>({});
  const [autosave] = useState(() => createAutosave({ schoolId, quizId, attemptId }, queryClient, t("save.failed"), setSave, setSavedClock));

  const fromPaper = clockFrom(attempt, receivedAt);
  const clock = savedClock ? newerClock(fromPaper, savedClock) : fromPaper;
  const left = remainingMs(clock, Math.max(now, clock.at));
  const timeUp = left === 0;
  const almostUp = left !== null && left <= LAST_FLUSH_MS;
  const warning = warningFor(left);
  const locked = timeUp || save.status === "closed";
  const timed = clock.deadline !== null;
  const paperKey = qzk.paper(schoolId, quizId, attemptId);
  const answered = attempt.questions.filter((q) => isAnswered(drafts[q.id])).length;

  useEffect(() => {
    autosave.resume();
    const hidden = () => {
      if (document.visibilityState === "hidden") void autosave.flush();
    };
    const leaving = (event: BeforeUnloadEvent) => {
      if (autosave.unsaved()) event.preventDefault();
    };
    document.addEventListener("visibilitychange", hidden);
    window.addEventListener("beforeunload", leaving);
    return () => {
      document.removeEventListener("visibilitychange", hidden);
      window.removeEventListener("beforeunload", leaving);
      autosave.suspend();
    };
  }, [autosave]);

  useEffect(() => {
    if (!timed) return;
    const timer = setInterval(() => setNow(performance.now()), 500);
    return () => clearInterval(timer);
  }, [timed]);

  useEffect(() => {
    if (almostUp) void autosave.flush();
  }, [almostUp, autosave]);

  useEffect(() => {
    if (!timeUp) return;
    const ask = () => void queryClient.invalidateQueries({ queryKey: qzk.paper(schoolId, quizId, attemptId) });
    void autosave.flush().then(ask);
    const timer = setInterval(ask, ENDING_POLL_MS);
    return () => clearInterval(timer);
  }, [timeUp, autosave, queryClient, schoolId, quizId, attemptId]);

  function change(questionId: string, draft: AnswerDraft) {
    const before = drafts[questionId];
    setDrafts((prev) => ({ ...prev, [questionId]: draft }));
    const entry = entryFor(questionId, draft);
    // Nothing is sent while the answer stays the same (a half-typed number, for example).
    if (!before || JSON.stringify(entryFor(questionId, before)) !== JSON.stringify(entry)) autosave.set(entry);
  }

  async function handIn(savedOnly: boolean) {
    setSubmitting(true);
    setSubmitError(null);
    try {
      if (!savedOnly && !(await autosave.flush())) {
        setDialog("unsaved");
        return;
      }
      const result = await submitAttempt(schoolId, quizId, attemptId);
      queryClient.setQueryData(paperKey, { attempt: result, receivedAt: performance.now() });
      void queryClient.invalidateQueries({ queryKey: qzk.cards(schoolId) });
      setDialog(null);
    } catch (caught) {
      setSubmitError(errorMessage(caught, t("submitFailed")));
      void queryClient.invalidateQueries({ queryKey: paperKey });
    } finally {
      setSubmitting(false);
    }
  }

  function jump(questionId: string) {
    const heading = headings.current[questionId];
    heading?.focus();
    heading?.scrollIntoView({ block: "start" });
  }

  const unanswered = attempt.questions.length - answered;

  return (
    <div className="flex flex-col gap-4" data-testid="quiz-paper">
      <header className="flex flex-col gap-1">
        <h1 className="text-2xl font-bold break-words">{attempt.title}</h1>
        <p className="text-sm text-muted-foreground">{t("attemptNumber", { number: attempt.attemptNumber })}</p>
        {attempt.instructions ? <p className="break-words whitespace-pre-wrap">{attempt.instructions}</p> : null}
      </header>

      <div className="sticky top-0 z-10 flex flex-col gap-2 rounded-2xl border bg-card p-3 shadow-sm">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <p className={cn("flex items-center gap-2 font-bold", left !== null && left <= 60_000 && "text-destructive")}>
            <ClockIcon aria-hidden className="size-5" />
            {left === null ? (
              t("noLimit")
            ) : (
              <span role="timer" data-testid="quiz-timer">
                {t("timeLeft", { time: formatRemaining(left) })}
              </span>
            )}
          </p>
          <p className="text-sm font-medium">{t("answered", { count: answered, total: attempt.questions.length })}</p>
        </div>
        {attempt.deadlineAt ? <p className="text-sm text-muted-foreground">{t("ends", { time: formatInstant(attempt.deadlineAt) })}</p> : null}
        <p role="status" className={cn("text-sm", save.status === "failed" || save.status === "retrying" ? "font-medium text-destructive" : "text-muted-foreground")} data-testid="quiz-save-status">
          {save.status === "idle" ? "" : save.status === "saved" ? t("save.saved") : save.status === "retrying" ? t("save.retrying") : save.status === "failed" ? (save.message ?? t("save.failed")) : save.status === "closed" ? t("save.closed") : t("save.saving")}
        </p>
        <nav aria-label={t("jumpLabel")}>
          <ul className="flex flex-wrap gap-1.5">
            {attempt.questions.map((question, index) => {
              const done = isAnswered(drafts[question.id]);
              return (
                <li key={question.id}>
                  <button
                    type="button"
                    onClick={() => jump(question.id)}
                    aria-label={t(done ? "jumpAnswered" : "jump", { number: index + 1 })}
                    className={cn("grid size-9 place-items-center rounded-full border text-sm font-semibold", done ? "border-primary bg-primary text-primary-foreground" : "hover:bg-accent")}
                  >
                    {index + 1}
                  </button>
                </li>
              );
            })}
          </ul>
        </nav>
      </div>

      <p aria-live="assertive" className="sr-only">
        {warning ? t(`warning.${warning}`) : ""}
      </p>
      {timeUp ? (
        <p role="status" className="flex items-center gap-2 rounded-2xl bg-muted p-3 font-medium">
          <AlertTriangleIcon aria-hidden className="size-5 shrink-0" />
          {t("warning.up")}
        </p>
      ) : null}

      <form autoComplete="off" onSubmit={(e) => e.preventDefault()} className="flex flex-col gap-4">
        <ol className="flex flex-col gap-4">
          {attempt.questions.map((question, index) => (
            <li key={question.id} className="rounded-2xl border bg-card p-4">
              <fieldset className="flex min-w-0 flex-col gap-3">
                <legend className="contents">
                  <span
                    ref={(node) => {
                      headings.current[question.id] = node;
                    }}
                    tabIndex={-1}
                    className="block scroll-mt-52 text-sm font-bold text-muted-foreground outline-none focus-visible:underline"
                  >
                    {t("question", { number: index + 1, total: attempt.questions.length })} · {t("points", { points: question.points })}
                  </span>
                  <span className="block font-semibold break-words whitespace-pre-wrap">{question.prompt}</span>
                </legend>
                <QuestionInput question={question} draft={drafts[question.id] ?? { answer: {} }} disabled={locked || submitting} onChange={(draft) => change(question.id, draft)} />
              </fieldset>
            </li>
          ))}
        </ol>
        <Button
          type="button"
          className="min-h-11 self-end"
          disabled={locked || submitting}
          onClick={() => {
            setSubmitError(null);
            setDialog("confirm");
          }}
          data-testid="quiz-hand-in"
        >
          <SendIcon aria-hidden />
          {t("submit")}
        </Button>
      </form>

      {dialog ? (
        <ConfirmDialog
          title={t(dialog === "unsaved" ? "unsavedTitle" : "submitTitle")}
          description={dialog === "unsaved" ? t("unsavedBody") : unanswered > 0 ? `${t("unanswered", { count: unanswered })} ${t("submitBody")}` : t("submitBody")}
          confirmLabel={t(dialog === "unsaved" ? "submitSaved" : "submit")}
          destructive={dialog === "unsaved"}
          pending={submitting}
          error={submitError}
          onConfirm={() => void handIn(dialog === "unsaved")}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </div>
  );
}
