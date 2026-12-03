"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { ProblemNotice } from "@/components/console/problem-notice";
import { useUnsavedGuard } from "@/components/messaging/use-unsaved-guard";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { hasProblemCode } from "@/lib/console/errors";
import { reviewProblem, type ReviewProblem } from "@/lib/lesson-plans/plan";
import { lpk, reviewPlan } from "@/lib/lesson-plans/queries";
import { LIMITS, type Decision, type Plan } from "@/lib/lesson-plans/types";

/**
 * The reviewer's decision about the submission on screen. It names the revision the reviewer read: when a newer one has
 * arrived the panel says so and waits until they say they read it. The comment is held by the page, so it survives a
 * refused or failed decision and a re-read of the plan.
 */
export function ReviewPanel({
  plan,
  comment,
  onComment,
  onReload,
}: {
  plan: Plan;
  comment: string;
  onComment: (value: string) => void;
  onReload: () => Promise<unknown>;
}) {
  const t = useTranslations("school.lessonPlans.review");
  const tp = useTranslations("school.lessonPlans.problems");
  const te = useTranslations("school.lessonPlans.editor");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const planId = plan.plan.id;
  const [readRevision, setReadRevision] = useState(plan.plan.revision);
  const [problem, setProblem] = useState<ReviewProblem | null>(null);
  const [confirming, setConfirming] = useState<Decision | null>(null);
  const [error, setError] = useState<unknown>(null);
  const newer = plan.plan.revision !== readRevision;
  const open = plan.actions.canReview;
  const stale = hasProblemCode(error, "lesson_plan.revision_changed", "lesson_plan.not_submitted", "lesson_plan.review_denied");
  // The comment is only in memory: say so before a link or a reload drops it.
  useUnsavedGuard(comment.trim() !== "", te("leaveWarning"));

  const decide = useMutation({
    gcTime: 0,
    mutationFn: (decision: Decision) =>
      reviewPlan(school.id, planId, { revision: readRevision, decision, ...(comment.trim() ? { comment: comment.trim() } : {}) }),
    onSuccess: async (decided) => {
      queryClient.setQueryData(lpk.plan(school.id, planId), decided);
      onComment("");
      setConfirming(null);
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: lpk.lists(school.id) });
    },
    onError: (caught) => {
      setConfirming(null);
      setError(caught);
    },
  });

  function ask(decision: Decision) {
    setError(null);
    const found = reviewProblem(decision, comment);
    setProblem(found);
    if (!found) setConfirming(decision);
  }

  return (
    <section aria-labelledby="lesson-plan-review-title" className="flex flex-col gap-3 rounded-3xl border bg-card p-5 shadow-xs sm:p-6" data-testid="lesson-plan-review">
      <h2 id="lesson-plan-review-title" className="text-lg font-bold">
        {t("title")}
      </h2>
      <p className="text-sm text-muted-foreground">{t("help", { number: readRevision })}</p>
      {newer ? (
        <div role="alert" className="flex flex-col gap-2 rounded-2xl bg-destructive/10 p-3 text-sm">
          <p className="font-medium text-destructive">{t("newer")}</p>
          <Button type="button" variant="outline" className="min-h-11 w-fit" onClick={() => setReadRevision(plan.plan.revision)}>
            {t("readNewer", { number: plan.plan.revision })}
          </Button>
        </div>
      ) : null}
      {!open ? (
        <p role="status" className="rounded-2xl border bg-muted p-3 text-sm">
          {t("closed")}
        </p>
      ) : null}
      <FormField label={t("comment")} hint={t("commentHint", { max: LIMITS.comment })} error={problem ? tp(problem, { max: LIMITS.comment }) : null}>
        {(props) => <Textarea {...props} rows={4} value={comment} onChange={(e) => onComment(e.target.value)} data-testid="lesson-plan-review-comment" />}
      </FormField>
      {error ? <ProblemNotice error={error} fallback={t("failed")} /> : null}
      {stale ? (
        <Button type="button" variant="outline" className="min-h-11 w-fit" onClick={() => void onReload().then(() => setError(null))}>
          {t("reload")}
        </Button>
      ) : null}
      <div className="flex flex-wrap gap-2">
        <Button type="button" className="min-h-11" disabled={!open || newer || decide.isPending} onClick={() => ask("APPROVED")} data-testid="lesson-plan-approve">
          {t("approve")}
        </Button>
        <Button type="button" variant="outline" className="min-h-11" disabled={!open || newer || decide.isPending} onClick={() => ask("CHANGES_REQUESTED")} data-testid="lesson-plan-request-changes">
          {t("requestChanges")}
        </Button>
      </div>
      {confirming ? (
        <ConfirmDialog
          destructive={false}
          title={t(confirming === "APPROVED" ? "approveTitle" : "changesTitle")}
          description={t("decisionBody", { number: readRevision })}
          confirmLabel={t(confirming === "APPROVED" ? "approve" : "requestChanges")}
          pending={decide.isPending}
          onConfirm={() => decide.mutate(confirming)}
          onClose={() => setConfirming(null)}
        />
      ) : null}
    </section>
  );
}
