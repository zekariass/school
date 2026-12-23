"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { PenLineIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { FormDialog } from "@/components/school/form-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogIcon, DialogTitle } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { describeAnswer } from "@/lib/quizzes/describe";
import { qzk } from "@/lib/quizzes/keys";
import { gradeDraftsFrom, gradeEntries, MAX_FEEDBACK, type GradeDraft, type GradeProblem } from "@/lib/quizzes/staff/grade-form";
import { gradeAttempt } from "@/lib/quizzes/staff/queries";
import type { AttemptAnswer, AttemptDetail, GradeEntry } from "@/lib/quizzes/staff/types";
import { AnswerValue } from "../answer-value";
import { useAttempt } from "./use-quizzes";

interface Props {
  schoolId: string;
  classId: string;
  quizId: string;
  attemptId: string;
  /** The API lets this person write the quiz's column and its marks are not published. */
  canGrade: boolean;
  onClose: () => void;
}

/**
 * One handed-in attempt: what the student answered, the key, and the points. The points of an essay are given here; those of
 * any other answer can be corrected. A changed attempt is refused by the API and read again.
 */
export function GradeDialog(props: Props) {
  const t = useTranslations("school.quizzes.grading");
  const query = useAttempt(props.schoolId, props.classId, props.quizId, props.attemptId);
  const detail = query.data;

  if (detail && props.canGrade && detail.attempt.status !== "IN_PROGRESS") {
    return <GradeForm key={detail.attempt.version} {...props} detail={detail} />;
  }
  return (
    <Dialog open onOpenChange={(open) => !open && props.onClose()}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-2xl">
        <div className="mb-1 flex items-start gap-3">
          <DialogIcon icon={PenLineIcon} />
          <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
            <DialogTitle>{detail?.attempt.studentName ?? t("title")}</DialogTitle>
            <DialogDescription>{detail?.attempt.status === "IN_PROGRESS" ? t("inProgress") : t("readOnly")}</DialogDescription>
          </DialogHeader>
        </div>
        {detail ? (
          <Answers answers={detail.answers} />
        ) : query.isError ? (
          <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
        ) : (
          <LoadingRows rows={3} />
        )}
        <DialogFooter>
          <Button type="button" variant="outline" onClick={props.onClose}>
            {t("close")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function GradeForm({ schoolId, classId, quizId, attemptId, detail, onClose }: Props & { detail: AttemptDetail }) {
  const t = useTranslations("school.quizzes.grading");
  const queryClient = useQueryClient();
  const [drafts, setDrafts] = useState<Record<string, GradeDraft>>(() => gradeDraftsFrom(detail.answers));
  const [problems, setProblems] = useState<Record<string, GradeProblem>>({});
  const [error, setError] = useState<string | null>(null);

  const save = useMutation({
    gcTime: 0,
    mutationFn: (entries: GradeEntry[]) => gradeAttempt(schoolId, classId, quizId, attemptId, entries, detail.attempt.version),
    onSuccess: async () => {
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: qzk.classAll(schoolId, classId) });
    },
    // The API's sentence. What was typed stays; closing and opening the attempt reads it afresh.
    onError: async (caught) => {
      setError(errorMessage(caught, t("failed")));
      await queryClient.invalidateQueries({ queryKey: qzk.attempts(schoolId, classId, quizId) });
    },
  });

  return (
    <FormDialog
      title={detail.attempt.studentName ?? t("title")}
      description={t("help")}
      icon={PenLineIcon}
      submitLabel={t("save")}
      pending={save.isPending}
      error={error}
      onClose={onClose}
      className="sm:max-w-2xl"
      onSubmit={() => {
        setError(null);
        const result = gradeEntries(detail.answers, drafts);
        setProblems(result.problems);
        if (Object.keys(result.problems).length > 0) return;
        if (result.entries.length === 0) {
          setError(t("nothing"));
          return;
        }
        save.mutate(result.entries);
      }}
    >
      {detail.attempt.score !== undefined && detail.attempt.maxScore !== undefined ? (
        <p className="font-semibold">{t("score", { score: detail.attempt.score, max: detail.attempt.maxScore })}</p>
      ) : null}
      <Answers
        answers={detail.answers}
        fields={(answer) => {
          const draft = drafts[answer.questionId] ?? { points: "", feedback: "" };
          const set = (patch: Partial<GradeDraft>) => setDrafts((prev) => ({ ...prev, [answer.questionId]: { ...draft, ...patch } }));
          const problem = problems[answer.questionId];
          return (
            <div className="grid gap-3 sm:grid-cols-[9rem_1fr]">
              <FormField label={t("points", { max: answer.points })} error={problem ? t(problem, { max: answer.points }) : null}>
                {(props) => <Input {...props} inputMode="decimal" autoComplete="off" value={draft.points} onChange={(e) => set({ points: e.target.value })} />}
              </FormField>
              <FormField label={t("feedback")}>
                {(props) => <Textarea {...props} rows={2} maxLength={MAX_FEEDBACK} value={draft.feedback} onChange={(e) => set({ feedback: e.target.value })} />}
              </FormField>
            </div>
          );
        }}
      />
    </FormDialog>
  );
}

function Answers({ answers, fields }: { answers: readonly AttemptAnswer[]; fields?: (answer: AttemptAnswer) => React.ReactNode }) {
  const t = useTranslations("school.quizzes.grading");
  const tq = useTranslations("school.quizzes.question");
  const labels = { none: t("noAnswer"), yes: tq("true"), no: tq("false") };
  return (
    <ol className="flex flex-col gap-4">
      {answers.map((answer, index) => (
        <li key={answer.questionId} className="flex flex-col gap-2 rounded-2xl border p-3" data-testid="graded-answer">
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-sm font-bold text-muted-foreground">{tq("number", { number: index + 1 })}</span>
            {answer.needsGrading ? <Badge variant="warning">{t("waiting")}</Badge> : null}
            {answer.gradedByTeacher ? <Badge variant="outline">{t("byTeacher")}</Badge> : null}
          </div>
          <p className="font-semibold break-words whitespace-pre-wrap">{answer.prompt}</p>
          <div className="text-sm">
            <p className="font-semibold text-muted-foreground">{t("studentAnswer")}</p>
            <AnswerValue value={describeAnswer(answer.type, answer.options, answer.targets, answer.answer)} labels={labels} />
          </div>
          {answer.type !== "ESSAY" && answer.key ? (
            <div className="text-sm">
              <p className="font-semibold text-muted-foreground">{tq("rightAnswer")}</p>
              <AnswerValue value={describeAnswer(answer.type, answer.options, answer.targets, answer.key)} labels={labels} />
              {answer.key.tolerance ? <p className="text-muted-foreground">{tq("toleranceValue", { tolerance: answer.key.tolerance })}</p> : null}
            </div>
          ) : null}
          {answer.isCorrect === true || answer.isCorrect === false ? <p className="text-sm">{t(answer.isCorrect ? "checkRight" : "checkWrong")}</p> : null}
          {fields ? (
            fields(answer)
          ) : (
            <p className="text-sm">
              {answer.pointsAwarded !== undefined ? t("awarded", { points: answer.pointsAwarded, max: answer.points }) : t("notScored")}
              {answer.feedback ? <span className="block break-words whitespace-pre-wrap">{answer.feedback}</span> : null}
            </p>
          )}
        </li>
      ))}
    </ol>
  );
}
