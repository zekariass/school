"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { MessageSquareTextIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { LoadingRows } from "@/components/console/states";
import { RubricPicker } from "@/components/grading/rubric-picker";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { submissionFingerprint } from "@/lib/portfolio/composer";
import { buildFeedbackBody, feedbackForm, feedbackProblem, MAX_CRITERION_COMMENT, MAX_FEEDBACK, type FeedbackProblem } from "@/lib/portfolio/feedback";
import { createFeedback, fetchRubricChoices, PORTFOLIO_GC_MS, pfk, updateFeedback, type PortfolioFeedback, type PortfolioFeedbackBody } from "@/lib/portfolio/queries";
import { Notice } from "@/components/ui/notice";

/**
 * Writing (or changing) formal feedback: a note, a rubric of the school with one level for each criterion, or both. The
 * rubrics offered are those the API lists for this teacher; where it refuses (grading is off) the note alone can still be
 * sent. Nothing typed is lost when the API refuses, and a new feedback keeps its `Idempotency-Key` while the same body is
 * retried.
 */
export function FeedbackDialog({ schoolId, itemId, existing, onClose }: { schoolId: string; itemId: string; existing?: PortfolioFeedback; onClose: () => void }) {
  const t = useTranslations("school.portfolio.feedback");
  const queryClient = useQueryClient();
  const [state, setState] = useState(() => feedbackForm(existing));
  const [tried, setTried] = useState<FeedbackProblem | null>(null);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);
  const rubrics = useQuery({
    queryKey: pfk.rubrics(schoolId),
    queryFn: () => fetchRubricChoices(schoolId),
    staleTime: 60_000,
    gcTime: PORTFOLIO_GC_MS,
    retry: false,
  });
  const rubric = rubrics.data?.find((r) => r.id === state.rubricId);
  const unavailable = !!state.rubricId && !rubrics.isPending && !rubric;

  const save = useMutation({
    gcTime: 0,
    mutationFn: (body: PortfolioFeedbackBody) => {
      if (existing) return updateFeedback(schoolId, itemId, existing.id, body);
      const fingerprint = submissionFingerprint(body);
      if (key.current?.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
      return createFeedback(schoolId, itemId, body, key.current.key);
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: pfk.all });
      toast.success(t(existing ? "saved" : "sent"));
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  function send() {
    setError(null);
    const problem = feedbackProblem(state, rubric);
    setTried(problem);
    if (problem || (state.rubricId && rubrics.isPending)) return;
    save.mutate(buildFeedbackBody(state, rubric));
  }

  const problem = tried ? feedbackProblem(state, rubric) : null;

  return (
    <FormDialog
      title={t(existing ? "editTitle" : "newTitle")}
      description={t("help")}
      icon={MessageSquareTextIcon}
      submitLabel={t(existing ? "save" : "send")}
      pending={save.isPending}
      error={error}
      onSubmit={send}
      onClose={onClose}
      className="sm:max-w-2xl"
    >
      <div className="flex flex-col gap-4" data-testid="portfolio-feedback-dialog">
        <FormField label={t("note")} hint={t("count", { count: state.body.length, max: MAX_FEEDBACK })}>
          {(props) => (
            <Textarea
              {...props}
              rows={4}
              value={state.body}
              maxLength={MAX_FEEDBACK}
              onChange={(event) => setState({ ...state, body: event.target.value })}
              disabled={save.isPending}
              data-testid="portfolio-feedback-body"
            />
          )}
        </FormField>

        {rubrics.isPending ? (
          <LoadingRows rows={1} />
        ) : rubrics.isError ? (
          <Notice tone="neutral" role="status" data-testid="portfolio-feedback-no-rubrics">
            {t("rubricsUnavailable")} {errorMessage(rubrics.error, "")}
          </Notice>
        ) : rubrics.data.length > 0 || state.rubricId ? (
          <SelectField
            label={t("rubric")}
            value={state.rubricId}
            onChange={(rubricId) => setState({ ...state, rubricId })}
            options={rubrics.data.map((r) => ({ value: r.id, label: r.title }))}
            noneLabel={t("noRubric")}
            placeholder={t("chooseRubric")}
            disabled={save.isPending}
          />
        ) : null}

        {unavailable ? (
          <div className="flex flex-col items-start gap-2 rounded-lg border border-warning/50 bg-warning/10 p-3 text-sm">
            <p>{t("rubricGone")}</p>
            <Button type="button" variant="outline" size="sm" onClick={() => setState({ ...state, rubricId: "" })} data-testid="portfolio-feedback-drop-rubric">
              {t("withoutRubric")}
            </Button>
          </div>
        ) : null}
        {rubric ? (
          <RubricPicker rubric={rubric} choices={state.choices} onChange={(choices) => setState({ ...state, choices })} commentMaxLength={MAX_CRITERION_COMMENT} />
        ) : null}

        {problem ? (
          <p role="alert" className="text-sm font-medium text-destructive" data-testid="portfolio-feedback-problem">
            {t(`problems.${problem}`)}
          </p>
        ) : null}
      </div>
    </FormDialog>
  );
}
