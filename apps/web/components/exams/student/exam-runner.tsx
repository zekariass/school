"use client";

import { AlertTriangleIcon, ArrowLeftIcon, ArrowRightIcon, ClockIcon, CloudCheckIcon, CloudOffIcon, LogOutIcon, SendIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef, useState, useSyncExternalStore } from "react";
import { LoadingRows } from "@/components/console/states";
import { QuestionInput } from "@/components/quizzes/student/question-input";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Button } from "@/components/ui/button";
import { useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { answeredTotal, type ExamEndReason } from "@/lib/exams/student/model";
import { STUDENT_EXAMS } from "@/lib/exams/student/paths";
import { fetchExamPage, reportExamSignals, saveExamAnswers, startExam, submitExam } from "@/lib/exams/student/queries";
import { ExamRun, type ExamRunState } from "@/lib/exams/student/run";
import type { ExamSession } from "@/lib/exams/student/types";
import { formatRemaining, warningFor } from "@/lib/quizzes/student/clock";
import { cn } from "@/lib/utils";
import { TakeBackCard } from "./take-back";

interface Props {
  schoolId: string;
  sittingId: string;
  deviceKey: string;
  session: ExamSession;
  /** The monotonic clock when `session` arrived. */
  receivedAt: number;
  accessCodeRequired: boolean;
  onEnded: (reason: ExamEndReason) => void;
  onLeft: () => void;
}

/**
 * The paper of a running exam. All of its behaviour is `ExamRun`; this connects it to the browser (visibility, focus,
 * connection, the clock's tick, closing the tab) and draws it.
 */
export function ExamRunner({ schoolId, sittingId, deviceKey, session, receivedAt, accessCodeRequired, onEnded, onLeft }: Props) {
  const t = useTranslations("family.exams.run");
  const tq = useTranslations("family.quizzes.attempt");
  const router = useRouter();
  const [run] = useState(
    () =>
      new ExamRun(
        {
          page: (index) => fetchExamPage(schoolId, sittingId, deviceKey, index),
          save: (sequence, answers, timeoutMs) => saveExamAnswers(schoolId, sittingId, deviceKey, sequence, answers, timeoutMs),
          submit: () => submitExam(schoolId, sittingId, deviceKey),
          start: (accessCode) => startExam(schoolId, sittingId, deviceKey, accessCode),
          signals: (batch) => reportExamSignals(schoolId, sittingId, deviceKey, batch),
          now: () => performance.now(),
          message: errorMessage,
          texts: { saveFailed: tq("save.failed"), pageFailed: t("pageFailed"), submitFailed: t("submitFailed"), submitUnconfirmed: t("submitUnconfirmed") },
          onEnded,
        },
        session,
        receivedAt,
      ),
  );
  const state = useSyncExternalStore(run.subscribe, run.getSnapshot, run.getSnapshot);

  useEffect(() => {
    run.attach();
    const visibility = () => run.focus(document.visibilityState === "visible");
    const blurred = () => run.focus(false);
    const focused = () => run.focus(true);
    const online = () => run.connection(true);
    const offline = () => run.connection(false);
    const closing = (event: BeforeUnloadEvent) => {
      if (run.unsaved()) event.preventDefault();
    };
    document.addEventListener("visibilitychange", visibility);
    window.addEventListener("blur", blurred);
    window.addEventListener("focus", focused);
    window.addEventListener("online", online);
    window.addEventListener("offline", offline);
    window.addEventListener("beforeunload", closing);
    if (!navigator.onLine) offline();
    const timer = setInterval(() => run.tick(), 500);
    return () => {
      clearInterval(timer);
      document.removeEventListener("visibilitychange", visibility);
      window.removeEventListener("blur", blurred);
      window.removeEventListener("focus", focused);
      window.removeEventListener("online", online);
      window.removeEventListener("offline", offline);
      window.removeEventListener("beforeunload", closing);
      run.detach();
    };
  }, [run]);

  return (
    <ExamPaperView
      run={run}
      state={state}
      session={session}
      accessCodeRequired={accessCodeRequired}
      onLeave={async () => {
        await run.leave();
        onLeft();
        router.push(STUDENT_EXAMS);
      }}
    />
  );
}

type RunActions = Pick<ExamRun, "goTo" | "retryPage" | "change" | "saveNow" | "handIn" | "dismissUnsaved" | "takeBack">;

/** What a running exam looks like. Calm on purpose: the time, the page's questions and whether they are saved. */
export function ExamPaperView({
  run,
  state,
  session,
  accessCodeRequired,
  onLeave,
}: {
  run: RunActions;
  state: ExamRunState;
  session: ExamSession;
  accessCodeRequired: boolean;
  onLeave: () => Promise<void>;
}) {
  const t = useTranslations("family.exams.run");
  const tq = useTranslations("family.quizzes.attempt");
  const [dialog, setDialog] = useState<"leave" | "submit" | null>(null);
  const [leaving, setLeaving] = useState(false);
  const heading = useRef<HTMLHeadingElement>(null);
  const shown = useRef(state.page);

  // After a move to another page the keyboard and a screen reader start at its top.
  useEffect(() => {
    if (shown.current === state.page) return;
    shown.current = state.page;
    heading.current?.focus();
    heading.current?.scrollIntoView({ block: "start" });
  }, [state.page]);

  const current = state.pages[state.page];
  const total = session.questionCount;
  const answered = answeredTotal(state.baseline, state.initial, state.drafts, total);
  const unanswered = total - answered;
  const timeUp = state.left === 0;
  const warning = warningFor(state.left);
  const locked = timeUp || state.held !== null || state.submitting;
  const lastPage = state.page >= session.pageCount - 1;
  const first = state.page * session.questionsPerPage + 1;
  const trouble = state.save.status === "failed" || state.save.status === "retrying" || state.save.status === "device";
  const saveText =
    state.save.status === "idle"
      ? ""
      : state.save.status === "saved"
        ? t("saved")
        : state.save.status === "retrying"
          ? t("retrying")
          : state.save.status === "failed"
            ? (state.save.message ?? tq("save.failed"))
            : state.save.status === "device"
              ? t("deviceHeld")
              : state.save.status === "closed"
                ? tq("save.closed")
                : tq("save.saving");

  return (
    <div className="flex flex-col gap-4" data-testid="exam-paper">
      <div className="sticky top-0 z-10 flex flex-col gap-2 border-b bg-background py-2">
        <div className="flex flex-wrap items-center gap-3">
          <Button type="button" variant="ghost" className="min-h-11" onClick={() => setDialog("leave")} data-testid="exam-leave">
            <LogOutIcon aria-hidden />
            {t("leave")}
          </Button>
          <p className="me-auto text-sm font-semibold">{t("page", { number: state.page + 1, total: session.pageCount })}</p>
          <p
            className={cn("flex min-h-9 items-center gap-1.5 rounded-full bg-muted px-3 font-bold tabular-nums", state.left !== null && state.left <= 60_000 && "bg-destructive/10 text-destructive")}
          >
            <ClockIcon aria-hidden className="size-4" />
            {state.left === null ? (
              tq("noLimit")
            ) : (
              <span role="timer" data-testid="exam-timer">
                {tq("timeLeft", { time: formatRemaining(state.left) })}
              </span>
            )}
          </p>
        </div>
        <nav aria-label={t("pages")}>
          <ul className="flex gap-1 overflow-x-auto pb-1">
            {Array.from({ length: session.pageCount }, (_, index) => (
              <li key={index} className="shrink-0">
                <button
                  type="button"
                  aria-current={index === state.page ? "page" : undefined}
                  aria-label={t("goToPage", { number: index + 1 })}
                  disabled={state.submitting}
                  onClick={() => run.goTo(index)}
                  className={cn("grid size-9 place-items-center rounded-full border text-sm font-semibold", index === state.page ? "border-primary bg-primary text-primary-foreground" : "hover:bg-accent")}
                >
                  {index + 1}
                </button>
              </li>
            ))}
          </ul>
        </nav>
      </div>

      <p aria-live="assertive" className="sr-only">
        {warning === "up" ? t("timeUp") : warning ? tq(`warning.${warning}`) : ""}
      </p>
      {/* Only trouble is announced: a screen reader does not hear every save. */}
      <p aria-live="polite" className="sr-only">
        {trouble ? saveText : ""}
      </p>

      <h1 ref={heading} tabIndex={-1} className="scroll-mt-32 text-xl font-bold break-words outline-none">
        {session.title}
      </h1>
      <p className="text-sm text-muted-foreground">{tq("answered", { count: answered, total })}</p>
      {state.page === 0 && session.instructions ? <p className="break-words whitespace-pre-wrap">{session.instructions}</p> : null}

      {!state.online ? <Notice icon={CloudOffIcon} text={t("offline")} /> : null}
      {state.keptOther ? <Notice icon={AlertTriangleIcon} text={t("keptOther")} /> : null}
      {timeUp ? <Notice icon={ClockIcon} text={t("timeUp")} /> : null}
      {state.held ? <TakeBackCard detail={state.held.detail} accessCodeRequired={accessCodeRequired} onTakeBack={(code) => run.takeBack(code)} /> : null}

      {current ? (
        <form autoComplete="off" onSubmit={(e) => e.preventDefault()}>
          <ol className="flex flex-col gap-4">
            {current.questions.map((question, index) => (
              <li key={question.id} className="rounded-2xl border bg-card p-4">
                <fieldset className="flex min-w-0 flex-col gap-3">
                  <legend className="contents">
                    <span className="block text-sm font-bold text-muted-foreground">
                      {tq("question", { number: first + index, total })} · {tq("points", { points: question.points })}
                    </span>
                    <span className="block font-semibold break-words whitespace-pre-wrap">{question.prompt}</span>
                  </legend>
                  <QuestionInput question={question} draft={state.drafts[question.id] ?? { answer: {} }} disabled={locked} onChange={(draft) => run.change(question.id, draft)} />
                </fieldset>
              </li>
            ))}
          </ol>
        </form>
      ) : state.pageError ? (
        <div role="alert" className="flex flex-wrap items-center justify-between gap-3 rounded-xl bg-destructive/10 p-4 text-sm font-medium text-destructive">
          <p>{state.online ? state.pageError : t("pageOffline")}</p>
          <Button type="button" variant="outline" size="sm" onClick={() => run.retryPage()}>
            {t("retry")}
          </Button>
        </div>
      ) : state.held === null ? (
        <LoadingRows rows={3} />
      ) : null}

      {state.submitError && !state.askUnsaved && dialog !== "submit" ? (
        <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {state.submitError}
        </p>
      ) : null}

      <div className="sticky bottom-0 flex flex-col gap-2 border-t bg-background py-3">
        <div className="flex flex-wrap items-center justify-center gap-2">
          <p className={cn("flex items-center gap-1.5 text-sm", trouble ? "font-medium text-destructive" : "text-muted-foreground")} data-testid="exam-save-status">
            {state.save.status === "idle" ? null : trouble ? <AlertTriangleIcon aria-hidden className="size-4 shrink-0" /> : <CloudCheckIcon aria-hidden className="size-4 shrink-0" />}
            {saveText}
          </p>
          {state.save.status === "failed" || state.save.status === "retrying" ? (
            <Button type="button" variant="outline" size="sm" onClick={() => run.saveNow()}>
              {t("saveAgain")}
            </Button>
          ) : null}
        </div>
        <div className="flex items-center justify-between gap-3">
          <Button type="button" variant="outline" className="min-h-11" disabled={state.page === 0 || state.submitting} onClick={() => run.goTo(state.page - 1)}>
            <ArrowLeftIcon aria-hidden />
            {t("previous")}
          </Button>
          {lastPage ? (
            <Button type="button" className="min-h-11" disabled={locked} onClick={() => setDialog("submit")} data-testid="exam-hand-in">
              <SendIcon aria-hidden />
              {tq("submit")}
            </Button>
          ) : (
            <Button type="button" className="min-h-11" disabled={state.submitting} onClick={() => run.goTo(state.page + 1)} data-testid="exam-next">
              {t("next")}
              <ArrowRightIcon aria-hidden />
            </Button>
          )}
        </div>
      </div>

      {dialog === "leave" ? (
        <ConfirmDialog
          title={t("leaveTitle")}
          description={state.save.status === "idle" || state.save.status === "saved" ? t("leaveBody") : t("leaveUnsaved")}
          confirmLabel={t("leaveConfirm")}
          pending={leaving}
          onConfirm={() => {
            setLeaving(true);
            void onLeave();
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === "submit" && !state.askUnsaved ? (
        <ConfirmDialog
          title={t("submitTitle")}
          description={unanswered > 0 ? `${tq("unanswered", { count: unanswered })} ${tq("submitBody")}` : tq("submitBody")}
          confirmLabel={tq("submit")}
          destructive={false}
          pending={state.submitting}
          error={state.submitError}
          onConfirm={() => void run.handIn(false)}
          onClose={() => {
            setDialog(null);
            run.dismissUnsaved();
          }}
        />
      ) : null}
      {state.askUnsaved ? (
        <ConfirmDialog
          title={tq("unsavedTitle")}
          description={tq("unsavedBody")}
          confirmLabel={tq("submitSaved")}
          pending={state.submitting}
          error={state.submitError}
          onConfirm={() => void run.handIn(true)}
          onClose={() => {
            setDialog(null);
            run.dismissUnsaved();
          }}
        />
      ) : null}
    </div>
  );
}

function Notice({ icon: Icon, text }: { icon: typeof ClockIcon; text: string }) {
  return (
    <p role="status" className="flex items-start gap-2 rounded-2xl bg-muted p-3 font-medium">
      <Icon aria-hidden className="mt-0.5 size-5 shrink-0" />
      {text}
    </p>
  );
}
