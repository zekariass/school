"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, EyeIcon, LibraryIcon, PencilIcon, PlayIcon, SendIcon, SquareIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { lazy, Suspense, useCallback, useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { useQuizExamCapabilities, useSitting } from "@/components/exams/staff/use-sitting";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { StatusBadge } from "@/components/grading/badges";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { exk } from "@/lib/exams/staff/keys";
import { gk } from "@/lib/grading/queries";
import { qzk } from "@/lib/quizzes/keys";
import { quizActions } from "@/lib/quizzes/staff/actions";
import { deleteQuiz, stepQuiz, transferResults, type QuizStep } from "@/lib/quizzes/staff/queries";
import type { QuizDetail, TransferResult } from "@/lib/quizzes/staff/types";
import type { AcademicPeriod, Subject } from "@/lib/school/queries";
import { AttemptsList } from "./attempts-list";
import { QuestionsEditor } from "./questions-editor";
import { QuestionsList } from "./questions-list";
import { QuizSettingsDialog } from "./settings-dialog";
import { useQuiz } from "./use-quizzes";
import { Notice } from "@/components/ui/notice";

/** The online-exam screens of a quiz are loaded when a school has them. */
const SittingSection = lazy(() => import("@/components/exams/staff/sitting-section").then((m) => ({ default: m.SittingSection })));
const ComposeDialog = lazy(() => import("@/components/exams/staff/compose-dialog").then((m) => ({ default: m.ComposeDialog })));

interface Props {
  schoolId: string;
  classId: string;
  quizId: string;
  subjects: readonly Subject[];
  periods: readonly AcademicPeriod[];
  onBack: () => void;
  onShowAssessments: () => void;
  onDirtyChange: (dirty: boolean) => void;
}

export function QuizDetailView(props: Props) {
  const t = useTranslations("school.quizzes");
  const query = useQuiz(props.schoolId, props.classId, props.quizId);
  if (query.data) return <QuizPanel {...props} quiz={query.data} />;
  return (
    <div className="flex flex-col gap-3">
      <Button type="button" variant="ghost" className="self-start" onClick={props.onBack}>
        <ArrowLeftIcon aria-hidden />
        {t("back")}
      </Button>
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : <LoadingRows rows={4} />}
    </div>
  );
}

type Action = QuizStep | "delete" | "transfer" | "edit" | "leave" | "compose" | null;
type Confirmed = QuizStep | "delete" | "transfer";

const CONFIRM_KEY: Record<Confirmed, "open" | "close" | "release" | "delete" | "transfer"> = {
  open: "open",
  close: "close",
  "release-answers": "release",
  delete: "delete",
  transfer: "transfer",
};

/**
 * One quiz as its teacher sees it. The buttons follow the quiz's own state and its `canWrite`;
 * the API checks every step again and its sentence is shown.
 */
export function QuizPanel({ schoolId, classId, quizId, subjects, periods, onBack, onShowAssessments, onDirtyChange, quiz }: Props & { quiz: QuizDetail }) {
  const t = useTranslations("school.quizzes");
  const queryClient = useQueryClient();
  const formatInstant = useFormatInstant(quiz.timeZone);
  const [action, setAction] = useState<Action>(null);
  const [error, setError] = useState<string | null>(null);
  const [dirty, setDirty] = useState(false);
  const [transferred, setTransferred] = useState<TransferResult | null>(null);
  const reportDirty = useCallback(
    (next: boolean) => {
      setDirty(next);
      onDirtyChange(next);
    },
    [onDirtyChange],
  );
  const can = quizActions(quiz);
  // The quiz's online exam: the API says whether there is one and what this person may do about it.
  const examCan = useQuizExamCapabilities(schoolId, classId, quizId).data;
  const sitting = useSitting(schoolId, classId, quizId, examCan?.scheduled === true);
  const exam = examCan?.scheduled ? (sitting.data ?? null) : null;
  // Closing an exam early and releasing its answers are for those who manage the sitting (the API says who).
  const runsSitting = exam === null || exam.canManage;
  // A sitting that has not opened is cancelled or changed, never closed (the API refuses 409 `exam.not_open_yet`).
  const sittingNotOpen = exam?.state === "SCHEDULED";
  // Questions copied from a bank replace what the editor holds: it is built again from the quiz.
  const [composed, setComposed] = useState(0);

  const refresh = () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: qzk.classAll(schoolId, classId) }),
      queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) }),
      queryClient.invalidateQueries({ queryKey: exk.sittingAll(schoolId, quizId) }),
    ]);
  const fail = (caught: unknown) => setError(errorMessage(caught, t("failed")));

  const step = useMutation({
    gcTime: 0,
    mutationFn: (which: QuizStep) => stepQuiz(schoolId, classId, quizId, which),
    onSuccess: async () => {
      toast.success(t("done"));
      setAction(null);
      await refresh();
    },
    onError: fail,
  });
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => deleteQuiz(schoolId, classId, quizId),
    onSuccess: async () => {
      toast.success(t("done"));
      queryClient.removeQueries({ queryKey: qzk.detail(schoolId, classId, quizId) });
      onBack();
      await queryClient.invalidateQueries({ queryKey: qzk.list(schoolId, classId) });
      await queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) });
    },
    onError: fail,
  });
  const transfer = useMutation({
    gcTime: 0,
    mutationFn: () => transferResults(schoolId, classId, quizId),
    onSuccess: async (result) => {
      setTransferred(result);
      toast.success(t("done"));
      setAction(null);
      await refresh();
    },
    onError: fail,
  });

  const open = (next: Action) => {
    setError(null);
    setAction(next);
  };
  const confirmed = action === "open" || action === "close" || action === "release-answers" || action === "delete" || action === "transfer" ? action : null;
  const moment = (instant: string | undefined) => (instant ? formatInstant(instant) : t("facts.noTime"));

  return (
    <div className="flex flex-col gap-4" data-testid="quiz-detail">
      <Button type="button" variant="ghost" className="self-start" onClick={() => (dirty ? open("leave") : onBack())}>
        <ArrowLeftIcon aria-hidden />
        {t("back")}
      </Button>
      <div className="flex flex-wrap items-center gap-2">
        <h3 className="text-xl font-bold break-words">{quiz.title}</h3>
        <Badge variant={quiz.status === "PUBLISHED" ? "success" : "outline"}>{t(`status.${quiz.status}`)}</Badge>
        {quiz.closed ? <Badge variant="info">{t("status.closed")}</Badge> : null}
      </div>
      {quiz.instructions ? <p className="break-words whitespace-pre-wrap">{quiz.instructions}</p> : null}

      <dl className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-3">
        <Fact label={t("facts.opens")} value={moment(quiz.opensAt)} />
        <Fact label={t("facts.closes")} value={moment(quiz.closedAt ?? quiz.closesAt)} />
        <Fact label={t("facts.timeLimit")} value={quiz.timeLimitMinutes ? t("facts.minutes", { minutes: quiz.timeLimitMinutes }) : t("facts.noLimit")} />
        <Fact label={t("facts.attempts")} value={String(quiz.attemptsAllowed)} />
        <Fact label={t("facts.scoring")} value={t(`settings.scoringPolicy.${quiz.scoringPolicy}`)} />
        <Fact label={t("facts.release")} value={quiz.answersReleased ? t("facts.released") : t(`settings.releaseOption.${quiz.answersRelease}`)} />
        <Fact label={t("facts.totalPoints")} value={String(quiz.totalPoints)} />
        <Fact label={t("facts.started")} value={t("facts.attemptCounts", { total: quiz.attempts.total, inProgress: quiz.attempts.inProgress, waiting: quiz.attempts.submitted })} />
        <div className="flex flex-col items-start">
          <dt className="text-muted-foreground">{t("facts.gradebook")}</dt>
          <dd>
            <StatusBadge status={quiz.assessmentStatus} />
          </dd>
        </div>
      </dl>
      <p className="text-sm text-muted-foreground">{t("settings.zoneNote", { zone: quiz.timeZone })}</p>

      <div className="flex flex-wrap gap-2">
        {can.edit ? (
          <>
            <Button type="button" variant="outline" onClick={() => open("edit")} data-testid="quiz-edit">
              <PencilIcon aria-hidden />
              {t("actions.edit")}
            </Button>
            <Button type="button" variant="outline" onClick={() => open("delete")} data-testid="quiz-delete">
              <Trash2Icon aria-hidden />
              {t("actions.delete")}
            </Button>
          </>
        ) : null}
        {can.give ? (
          <Button type="button" onClick={() => open("open")} disabled={dirty || quiz.questions.length === 0} data-testid="quiz-give">
            <PlayIcon aria-hidden />
            {t("actions.open")}
          </Button>
        ) : null}
        {can.close && runsSitting && !sittingNotOpen ? (
          <Button type="button" variant="outline" onClick={() => open("close")} data-testid="quiz-close">
            <SquareIcon aria-hidden />
            {t("actions.close")}
          </Button>
        ) : null}
        {can.releaseAnswers && runsSitting ? (
          <Button type="button" variant="outline" onClick={() => open("release-answers")} data-testid="quiz-release">
            <EyeIcon aria-hidden />
            {t("actions.release")}
          </Button>
        ) : null}
        {can.transfer ? (
          <Button type="button" onClick={() => open("transfer")} data-testid="quiz-transfer">
            <SendIcon aria-hidden />
            {t("actions.transfer")}
          </Button>
        ) : null}
      </div>
      {can.give && quiz.questions.length === 0 ? <p className="text-sm text-muted-foreground">{t("giveNeedsQuestions")}</p> : null}
      {transferred ? (
        <Notice tone="neutral" role="status" data-testid="quiz-transferred">
          {t("transferred", { saved: transferred.saved, unchanged: transferred.unchanged, conflicts: transferred.conflicts, rejected: transferred.rejected })}
        </Notice>
      ) : null}
      {quiz.status === "PUBLISHED" && quiz.assessmentStatus !== "PUBLISHED" ? (
        <div className="flex flex-wrap items-center gap-2 rounded-lg bg-muted p-3 text-sm">
          <p className="min-w-0 flex-1">{t("publishHint")}</p>
          <Button type="button" variant="outline" size="sm" onClick={onShowAssessments}>
            {t("goToAssessments")}
          </Button>
        </div>
      ) : null}

      {exam || examCan?.canSchedule ? (
        <Suspense fallback={<LoadingRows rows={2} />}>
          <SittingSection
            schoolId={schoolId}
            classId={classId}
            quizId={quizId}
            timeZone={quiz.timeZone}
            sitting={exam}
            canSchedule={examCan?.canSchedule === true}
            ready={!dirty && quiz.questions.length > 0}
            canGrade={can.grade}
          />
        </Suspense>
      ) : null}

      {quiz.status === "PUBLISHED" ? (
        <AttemptsList schoolId={schoolId} classId={classId} quizId={quizId} canGrade={can.grade} />
      ) : null}

      <section aria-labelledby="quiz-questions-title" className="flex flex-col gap-3">
        <h4 id="quiz-questions-title" className="text-lg font-bold">
          {t("questions.title")}
        </h4>
        {can.edit && examCan?.canCompose ? (
          <div className="flex flex-wrap items-center gap-2">
            <Button type="button" variant="outline" disabled={dirty} onClick={() => open("compose")} data-testid="quiz-compose">
              <LibraryIcon aria-hidden />
              {t("fromBank")}
            </Button>
            {dirty ? <span className="text-sm text-muted-foreground">{t("fromBankSaveFirst")}</span> : null}
          </div>
        ) : null}
        {can.edit ? (
          <QuestionsEditor key={composed} schoolId={schoolId} classId={classId} quiz={quiz} onDirtyChange={reportDirty} />
        ) : quiz.questions.length === 0 ? (
          <p className="text-muted-foreground">{t("questions.empty")}</p>
        ) : (
          <QuestionsList questions={quiz.questions} />
        )}
      </section>

      {action === "edit" ? <QuizSettingsDialog schoolId={schoolId} classId={classId} quiz={quiz} timeZone={quiz.timeZone} subjects={subjects} periods={periods} onClose={() => setAction(null)} /> : null}
      {action === "compose" ? (
        <Suspense fallback={null}>
          <ComposeDialog
            schoolId={schoolId}
            classId={classId}
            quizId={quizId}
            onClose={() => setAction(null)}
            onAdded={() => {
              setComposed((n) => n + 1);
              setAction(null);
            }}
          />
        </Suspense>
      ) : null}
      {action === "leave" ? (
        <ConfirmDialog
          title={t("confirm.leave.title")}
          description={t("confirm.leave.body")}
          confirmLabel={t("confirm.leave.confirm")}
          onConfirm={() => {
            setAction(null);
            onBack();
          }}
          onClose={() => setAction(null)}
        />
      ) : null}
      {confirmed ? (
        <ConfirmDialog
          title={t(`confirm.${CONFIRM_KEY[confirmed]}.title`)}
          description={t(`confirm.${CONFIRM_KEY[confirmed]}.body`)}
          confirmLabel={t(`confirm.${CONFIRM_KEY[confirmed]}.confirm`)}
          destructive={confirmed === "delete" || confirmed === "close"}
          pending={step.isPending || remove.isPending || transfer.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            if (confirmed === "delete") remove.mutate();
            else if (confirmed === "transfer") transfer.mutate();
            else step.mutate(confirmed);
          }}
          onClose={() => setAction(null)}
        />
      ) : null}
    </div>
  );
}

function Fact({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex flex-col">
      <dt className="text-muted-foreground">{label}</dt>
      <dd className="font-semibold break-words">{value}</dd>
    </div>
  );
}
