"use client";

import { PenLineIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { ABSENT_KEY, cellText, EXCUSED_KEY, formatScore, parseCell, type Draft } from "@/lib/grading/entry";
import { rubricPreview, type RubricChoice } from "@/lib/grading/rubric-scoring";
import type { GradebookAssessment, GradingResult, RubricScoreEntry } from "@/lib/grading/types";
import { MAX_FEEDBACK } from "@/lib/grading/view";
import { cn } from "@/lib/utils";
import { RubricPicker } from "./rubric-picker";
import { useRubrics } from "./use-grading";
import { ChipCheck } from "@/components/ui/chip";

type Status = "marked" | "absent" | "excused" | "none";
const STATUSES: readonly Status[] = ["marked", "absent", "excused", "none"];

function initialStatus(draft: Draft | undefined, base: GradingResult | undefined): Status {
  const text = draft ? draft.text : cellText(base);
  const parsed = parseCell(text, { rubric: true });
  if (draft?.rubricScores) return "marked";
  if (parsed.kind === "absent") return "absent";
  if (parsed.kind === "excused") return "excused";
  if (parsed.kind === "blank") return base?.rubricScores.length ? "marked" : "none";
  return "marked";
}

/**
 * The details of one mark: marked, absent, excused or none yet; the score (or, with a rubric, a level per criterion) and the
 * teacher's note to the student. "Apply" puts them into the grid as an unsaved change; nothing reaches the API before "Save
 * marks". The note is plain text and stays in memory only. The API checks everything again (range, levels) when it saves.
 */
export function MarkDialog({
  schoolId,
  studentName,
  assessment,
  rubricId,
  base,
  draft,
  onApply,
  onClose,
}: {
  schoolId: string;
  studentName: string;
  assessment: Pick<GradebookAssessment, "title" | "maxScore">;
  rubricId: string | undefined;
  base: GradingResult | undefined;
  draft: Draft | undefined;
  onApply: (draft: Draft) => void;
  onClose: () => void;
}) {
  const t = useTranslations("school.grading.mark");
  const rubrics = useRubrics(schoolId, !!rubricId);
  const rubric = rubricId ? rubrics.data?.find((r) => r.id === rubricId) : undefined;
  const [status, setStatus] = useState<Status>(() => initialStatus(draft, base));
  const [score, setScore] = useState(() => {
    const text = draft ? draft.text : cellText(base);
    return parseCell(text).kind === "score" ? text : "";
  });
  const [choices, setChoices] = useState<Record<string, RubricChoice>>(() => {
    const out: Record<string, RubricChoice> = {};
    const source: readonly RubricScoreEntry[] = draft?.rubricScores ?? base?.rubricScores ?? [];
    for (const s of source) out[s.criterionId] = { levelId: s.levelId, comment: s.comment ?? "" };
    return out;
  });
  const [feedback, setFeedback] = useState(draft?.feedback ?? base?.feedback ?? "");
  const [problem, setProblem] = useState<string | null>(null);

  const feedbackTooLong = feedback.length > MAX_FEEDBACK;

  function apply() {
    setProblem(null);
    if (feedbackTooLong) return;
    // The note is sent only when it was changed (absent = unchanged, empty = cleared).
    const feedbackPart: Partial<Draft> = feedback !== (base?.feedback ?? "") || draft?.feedback !== undefined ? { feedback } : {};
    if (status === "absent") return onApply({ text: ABSENT_KEY, ...feedbackPart });
    if (status === "excused") return onApply({ text: EXCUSED_KEY, ...feedbackPart });
    if (status === "none") return onApply({ text: "", ...feedbackPart });
    if (rubric) {
      const entries: RubricScoreEntry[] = [];
      for (const criterion of rubric.criteria) {
        const choice = choices[criterion.id];
        if (!choice?.levelId) return setProblem(t("rubricIncomplete"));
        entries.push({ criterionId: criterion.id, levelId: choice.levelId, ...(choice.comment.trim() ? { comment: choice.comment.trim() } : {}) });
      }
      return onApply({ text: formatScore(rubricPreview(rubric, choices)), rubricScores: entries, ...feedbackPart });
    }
    const parsed = parseCell(score);
    if (parsed.kind !== "score") return setProblem(t("scoreInvalid"));
    return onApply({ text: score.trim(), ...feedbackPart });
  }

  return (
    <FormDialog
      title={t("title", { name: studentName })}
      description={t("subtitle", { title: assessment.title })}
      icon={PenLineIcon}
      submitLabel={t("apply")}
      error={problem}
      onSubmit={apply}
      onClose={onClose}
      className="sm:max-w-2xl"
    >
      <div className="flex flex-col gap-4" data-testid="mark-dialog">
        <div role="radiogroup" aria-label={t("status")} className="flex flex-wrap gap-2">
          {STATUSES.map((value) => (
            <button
              key={value}
              type="button"
              role="radio"
              aria-checked={status === value}
              onClick={() => setStatus(value)}
              data-testid={`mark-status-${value}`}
              className={cn("inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", status === value ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
            >
              <ChipCheck selected={status === value} />
              {t(`statuses.${value}`)}
            </button>
          ))}
        </div>

        {status === "marked" ? (
          rubricId ? (
            rubrics.isPending ? (
              <LoadingRows rows={2} />
            ) : rubrics.isError ? (
              <ErrorNotice message={errorMessage(rubrics.error, t("rubricFailed"))} onRetry={() => void rubrics.refetch()} />
            ) : rubric ? (
              <RubricPicker rubric={rubric} choices={choices} onChange={setChoices} />
            ) : (
              <p role="status" className="text-sm text-muted-foreground">
                {t("rubricMissing")}
              </p>
            )
          ) : (
            <FormField label={t("score")} hint={assessment.maxScore === undefined ? undefined : t("scoreHint", { max: assessment.maxScore })}>
              {(props) => <Input {...props} inputMode="decimal" value={score} onChange={(e) => setScore(e.target.value)} data-testid="mark-score" />}
            </FormField>
          )
        ) : null}

        <FormField label={t("feedback")} hint={t("feedbackHint")} error={feedbackTooLong ? t("feedbackTooLong", { max: MAX_FEEDBACK }) : null}>
          {(props) => <Textarea {...props} rows={4} value={feedback} onChange={(e) => setFeedback(e.target.value)} data-testid="mark-feedback" />}
        </FormField>
      </div>
    </FormDialog>
  );
}
