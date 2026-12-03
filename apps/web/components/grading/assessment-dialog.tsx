"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ListChecksIcon, PencilIcon, SendIcon, Trash2Icon, Undo2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogIcon, DialogTitle } from "@/components/ui/dialog";
import { errorMessage } from "@/lib/console/errors";
import { deleteAssessment, gk, publishAssessment, unpublishAssessment } from "@/lib/grading/queries";
import { progressOf } from "@/lib/grading/view";
import type { UnpublishReason } from "@/lib/grading/types";
import type { AcademicPeriod, Subject } from "@/lib/school/queries";
import { AssessmentFormDialog } from "./assessment-form";
import { StatusBadge } from "./badges";
import { AssessmentObjectives } from "./objectives";
import { UnpublishDialog } from "./unpublish-dialog";
import { useAssessmentResults } from "./use-grading";

type Action = "edit" | "publish" | "unpublish" | "delete" | null;

/**
 * One assessment: where it stands (the API's counts and status), and the actions its caller may take. The buttons follow the
 * API's `canWrite` of the results answer and `GET /grading/capabilities` (`canManage` for taking results back); publishing and
 * deleting ask for a confirmation, and every refusal of the API (nothing to publish, marks entered, already published) is shown
 * as its own sentence in the dialog.
 */
export function AssessmentDialog({
  schoolId,
  classId,
  assessmentId,
  canManage,
  subjects,
  periods,
  onClose,
}: {
  schoolId: string;
  classId: string;
  assessmentId: string;
  canManage: boolean;
  subjects: readonly Subject[];
  periods: readonly AcademicPeriod[];
  onClose: () => void;
}) {
  const t = useTranslations("school.grading.dialog");
  const tt = useTranslations("school.grading.types");
  const tq = useTranslations("school.quizzes");
  const queryClient = useQueryClient();
  const detail = useAssessmentResults(schoolId, classId, assessmentId);
  const [action, setAction] = useState<Action>(null);
  const [error, setError] = useState<string | null>(null);

  const done = async (close: boolean) => {
    await queryClient.invalidateQueries({ queryKey: gk.all });
    setAction(null);
    if (close) onClose();
  };
  const fail = (caught: unknown) => setError(errorMessage(caught, t("failed")));

  const publish = useMutation({ gcTime: 0, mutationFn: () => publishAssessment(schoolId, classId, assessmentId), onSuccess: () => {
      toast.success(t("published"));
      return done(false);
    }, onError: fail });
  const unpublish = useMutation({
    gcTime: 0,
    mutationFn: (reason: UnpublishReason) => unpublishAssessment(schoolId, classId, assessmentId, reason),
    onSuccess: () => {
      toast.success(t("unpublished"));
      return done(false);
    },
    onError: fail,
  });
  const remove = useMutation({ gcTime: 0, mutationFn: () => deleteAssessment(schoolId, classId, assessmentId), onSuccess: () => {
      toast.success(t("deleted"));
      return done(true);
    }, onError: fail });

  const open = (next: Action) => {
    setError(null);
    setAction(next);
  };

  if (action === "edit" && detail.data)
    return <AssessmentFormDialog schoolId={schoolId} classId={classId} mode={{ kind: "edit", assessment: detail.data.assessment }} subjects={subjects} periods={periods} onClose={() => setAction(null)} />;

  const assessment = detail.data?.assessment;
  const canWrite = detail.data?.canWrite === true;
  const published = assessment?.status === "PUBLISHED";
  // An assessment of a plan is published and taken back only with its subject's marklist.
  const inPlan = !!assessment?.assessmentPlanComponentId;
  // The column of a quiz is changed and deleted with the quiz (the API refuses it here).
  const ofQuiz = assessment?.assessmentType === "QUIZ";
  const progress = assessment ? progressOf(assessment) : null;

  return (
    <>
      <Dialog open onOpenChange={(next) => !next && onClose()}>
        <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-xl">
          <div className="mb-1 flex items-start gap-3">
            <DialogIcon icon={ListChecksIcon} />
            <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
              <DialogTitle>{assessment?.title ?? t("loading")}</DialogTitle>
              <DialogDescription>{assessment ? tt(assessment.assessmentType) : t("loading")}</DialogDescription>
            </DialogHeader>
          </div>

          {detail.isPending ? (
            <LoadingRows rows={2} />
          ) : detail.isError ? (
            <ErrorNotice message={errorMessage(detail.error, t("loadFailed"))} onRetry={() => void detail.refetch()} />
          ) : assessment && progress ? (
            <div className="flex flex-col gap-4" data-testid="assessment-dialog">
              <div className="flex flex-wrap items-center gap-2">
                <StatusBadge status={assessment.status} />
                {assessment.resultsPublishedAt ? <span className="text-sm text-muted-foreground">{t("publishedNote")}</span> : null}
              </div>
              <dl className="grid grid-cols-2 gap-3 text-sm">
                <Fact label={t("facts.max")} value={assessment.maxScore === undefined ? "–" : String(assessment.maxScore)} />
                <Fact label={t("facts.weight")} value={assessment.weight ? String(assessment.weight) : "–"} />
                <Fact label={t("facts.date")} value={assessment.assessedOn ?? "–"} />
                <Fact label={t("facts.marked")} value={t("facts.markedValue", { marked: progress.marked, total: progress.of })} />
                <Fact label={t("facts.absent")} value={String(assessment.counts.absent)} />
                <Fact label={t("facts.excused")} value={String(assessment.counts.excused)} />
              </dl>
              {published ? <p className="rounded-xl bg-muted p-3 text-sm">{t("publishedHelp")}</p> : null}
              {inPlan ? (
                <p className="rounded-xl bg-muted p-3 text-sm" data-testid="assessment-in-plan">
                  {t("inPlan")}
                </p>
              ) : null}
              {ofQuiz ? (
                <p className="rounded-xl bg-muted p-3 text-sm" data-testid="assessment-of-quiz">
                  {tq("column")}
                </p>
              ) : null}
              <AssessmentObjectives schoolId={schoolId} classId={classId} assessmentId={assessmentId} canEdit={canWrite && !published} />
              {error && !action ? (
                <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
                  {error}
                </p>
              ) : null}
            </div>
          ) : null}

          <DialogFooter className="flex-wrap gap-2">
            {assessment && canWrite && !published ? (
              <>
                <Button type="button" variant="outline" onClick={() => open("edit")} data-testid="assessment-edit">
                  <PencilIcon aria-hidden />
                  {t("edit")}
                </Button>
                {ofQuiz ? null : (
                  <Button type="button" variant="outline" onClick={() => open("delete")} data-testid="assessment-delete">
                    <Trash2Icon aria-hidden />
                    {t("delete")}
                  </Button>
                )}
                {inPlan ? null : (
                  <Button type="button" onClick={() => open("publish")} data-testid="assessment-publish">
                    <SendIcon aria-hidden />
                    {t("publish")}
                  </Button>
                )}
              </>
            ) : null}
            {assessment && published && canManage && !inPlan ? (
              <Button type="button" variant="outline" onClick={() => open("unpublish")} data-testid="assessment-unpublish">
                <Undo2Icon aria-hidden />
                {t("unpublish")}
              </Button>
            ) : null}
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {action === "publish" ? (
        <ConfirmDialog
          title={t("confirmPublish.title")}
          description={t("confirmPublish.body")}
          confirmLabel={t("confirmPublish.confirm")}
          destructive={false}
          pending={publish.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            publish.mutate();
          }}
          onClose={() => setAction(null)}
        />
      ) : null}
      {action === "delete" ? (
        <ConfirmDialog
          title={t("confirmDelete.title")}
          description={t("confirmDelete.body")}
          confirmLabel={t("confirmDelete.confirm")}
          pending={remove.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            remove.mutate();
          }}
          onClose={() => setAction(null)}
        />
      ) : null}
      {action === "unpublish" ? (
        <UnpublishDialog
          title={t("confirmUnpublish.title")}
          description={t("confirmUnpublish.body")}
          pending={unpublish.isPending}
          error={error}
          onConfirm={(reason) => {
            setError(null);
            unpublish.mutate(reason);
          }}
          onClose={() => setAction(null)}
        />
      ) : null}
    </>
  );
}

function Fact({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex flex-col">
      <dt className="text-muted-foreground">{label}</dt>
      <dd className="font-semibold">{value}</dd>
    </div>
  );
}
