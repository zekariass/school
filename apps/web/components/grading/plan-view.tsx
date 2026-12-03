"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CheckIcon, ListTreeIcon, PencilIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { formatScore } from "@/lib/grading/entry";
import { PLAN_REASONS, planAssessments, type PlanAssessment } from "@/lib/grading/plan";
import { activatePlan, deletePlan, gk, putAssessmentComponent } from "@/lib/grading/queries";
import type { Assessment, Plan, PlanChangeReason } from "@/lib/grading/types";
import { PlanFormDialog, type PlanFormMode } from "./plan-form";
import { ReasonDialog } from "./reason-dialog";
import { useGradebook, usePlans } from "./use-grading";

/**
 * The assessment plan of one subject in one period: its weighted components and which assessment belongs to which. A DRAFT is
 * activated (the API checks that the weights add up to 100); once a mark is entered it is LOCKED and a change needs a reason.
 * `canEdit` only offers the buttons: the API decides again and its refusal is shown.
 */
export function PlanView({
  schoolId,
  classId,
  subjectId,
  periodId,
  assessments,
  canEdit,
}: {
  schoolId: string;
  classId: string;
  subjectId: string;
  periodId: string;
  /** Every assessment of the class (they carry the component each belongs to). */
  assessments: readonly Assessment[];
  canEdit: boolean;
}) {
  const t = useTranslations("school.grading.plan");
  const plans = usePlans(schoolId, classId, subjectId, periodId);
  const [form, setForm] = useState<PlanFormMode | null>(null);

  if (!subjectId || !periodId) return <EmptyNotice icon={ListTreeIcon}>{t("choose")}</EmptyNotice>;
  if (plans.isPending) return <LoadingRows rows={3} />;
  if (plans.isError) return <ErrorNotice message={errorMessage(plans.error, t("loadFailed"))} onRetry={() => void plans.refetch()} />;
  const plan = plans.data[0];

  return (
    <div className="flex flex-col gap-4" data-testid="plan-view">
      {plan ? (
        <PlanCard
          schoolId={schoolId}
          classId={classId}
          subjectId={subjectId}
          periodId={periodId}
          plan={plan}
          assessments={assessments}
          canEdit={canEdit}
          onEdit={() => setForm({ kind: "edit", plan })}
        />
      ) : (
        <EmptyNotice
          icon={ListTreeIcon}
          action={
            canEdit ? (
              <Button type="button" onClick={() => setForm({ kind: "create", subjectId, periodId })} data-testid="plan-new">
                <PlusIcon aria-hidden />
                {t("new")}
              </Button>
            ) : undefined
          }
        >
          {t("empty")}
        </EmptyNotice>
      )}
      {form ? <PlanFormDialog schoolId={schoolId} classId={classId} mode={form} onClose={() => setForm(null)} /> : null}
    </div>
  );
}

type Move = { assessmentId: string; componentId: string | undefined };

function PlanCard({
  schoolId,
  classId,
  subjectId,
  periodId,
  plan,
  assessments,
  canEdit,
  onEdit,
}: {
  schoolId: string;
  classId: string;
  subjectId: string;
  periodId: string;
  plan: Plan;
  assessments: readonly Assessment[];
  canEdit: boolean;
  onEdit: () => void;
}) {
  const t = useTranslations("school.grading.plan");
  const tt = useTranslations("school.grading.plan.componentTypes");
  const tr = useTranslations("school.grading.plan.reasons");
  const queryClient = useQueryClient();
  const book = useGradebook(schoolId, classId, subjectId, periodId);
  const [dialog, setDialog] = useState<"activate" | "delete" | Move | null>(null);
  const [error, setError] = useState<string | null>(null);

  const settle = async () => {
    setDialog(null);
    await queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) });
  };
  const fail = (e: unknown) => setError(errorMessage(e, t("failed")));
  const activate = useMutation({
    gcTime: 0,
    mutationFn: () => activatePlan(schoolId, classId, plan.id),
    onSuccess: () => {
      toast.success(t("activated"));
      return settle();
    },
    onError: fail,
  });
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => deletePlan(schoolId, classId, plan.id),
    onSuccess: () => {
      toast.success(t("deleted"));
      return settle();
    },
    onError: fail,
  });
  const link = useMutation({
    gcTime: 0,
    mutationFn: ({ assessmentId, componentId, reason }: Move & { reason?: PlanChangeReason }) => putAssessmentComponent(schoolId, classId, assessmentId, componentId, reason),
    onSuccess: () => {
      toast.success(t("linked"));
      return settle();
    },
    onError: fail,
  });

  const move = (next: Move) => {
    setError(null);
    // A plan whose marks are entered changes only with a reason.
    if (plan.status === "LOCKED") setDialog(next);
    else link.mutate(next);
  };
  const rows: PlanAssessment[] = planAssessments(plan, book.data?.assessments ?? [], assessments);

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant={plan.status === "DRAFT" ? "outline" : "default"} data-testid="plan-status">
          {t(`status.${plan.status}`)}
        </Badge>
        <span className="text-sm text-muted-foreground">{t("weightTotal", { total: formatScore(plan.weightTotal) })}</span>
        {canEdit ? (
          <span className="ms-auto flex flex-wrap gap-2">
            <Button type="button" variant="outline" onClick={onEdit} data-testid="plan-edit">
              <PencilIcon aria-hidden />
              {t("edit")}
            </Button>
            {plan.status !== "LOCKED" ? (
              <Button
                type="button"
                variant="outline"
                onClick={() => {
                  setError(null);
                  setDialog("delete");
                }}
                data-testid="plan-delete"
              >
                <Trash2Icon aria-hidden />
                {t("delete")}
              </Button>
            ) : null}
            {plan.status === "DRAFT" ? (
              <Button
                type="button"
                onClick={() => {
                  setError(null);
                  setDialog("activate");
                }}
                data-testid="plan-activate"
              >
                <CheckIcon aria-hidden />
                {t("activate")}
              </Button>
            ) : null}
          </span>
        ) : null}
      </div>
      <p className="text-sm text-muted-foreground">{t(`help.${plan.status}`)}</p>
      {error && !dialog ? <ErrorNotice message={error} /> : null}

      <ul className="grid gap-3 md:grid-cols-2">
        {plan.components.map((component) => (
          <li key={component.id} className="flex flex-col gap-1 rounded-2xl border bg-card p-4" data-testid="plan-component">
            <div className="flex flex-wrap items-center gap-2">
              <h3 className="text-base font-bold">{component.name}</h3>
              <Badge variant="outline">{tt(component.componentType)}</Badge>
            </div>
            <p className="text-sm">{t("componentFacts", { weight: formatScore(component.weightPct), max: formatScore(component.maxScore), assessments: component.assessments })}</p>
            {component.dropLowestN > 0 ? <p className="text-sm text-muted-foreground">{t("dropLowest", { count: component.dropLowestN })}</p> : null}
          </li>
        ))}
      </ul>

      {plan.status !== "DRAFT" ? (
        <section aria-labelledby="plan-assessments-title" className="flex flex-col gap-2">
          <h3 id="plan-assessments-title" className="text-base font-bold">
            {t("assessments.title")}
          </h3>
          <p className="text-sm text-muted-foreground">{t("assessments.help")}</p>
          {book.isPending ? (
            <LoadingRows rows={2} />
          ) : book.isError ? (
            <ErrorNotice message={errorMessage(book.error, t("loadFailed"))} onRetry={() => void book.refetch()} />
          ) : rows.length === 0 ? (
            <EmptyNotice>{t("assessments.empty")}</EmptyNotice>
          ) : (
            <ul className="flex flex-col gap-2">
              {rows.map(({ assessment, componentId }) => (
                <li key={assessment.id} className="grid items-end gap-2 rounded-2xl border p-3 sm:grid-cols-2" data-testid="plan-assessment">
                  <span className="font-medium">{assessment.title}</span>
                  <SelectField
                    label={t("assessments.component", { title: assessment.title })}
                    value={componentId ?? ""}
                    onChange={(next) => move({ assessmentId: assessment.id, componentId: next || undefined })}
                    options={plan.components.map((c) => ({ value: c.id, label: c.name }))}
                    noneLabel={t("assessments.none")}
                    disabled={!canEdit || assessment.status === "PUBLISHED" || link.isPending}
                  />
                </li>
              ))}
            </ul>
          )}
        </section>
      ) : null}

      {dialog === "activate" ? (
        <ConfirmDialog
          title={t("confirmActivate.title")}
          description={t("confirmActivate.body")}
          confirmLabel={t("activate")}
          destructive={false}
          pending={activate.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            activate.mutate();
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === "delete" ? (
        <ConfirmDialog
          title={t("confirmDelete.title")}
          description={t("confirmDelete.body")}
          confirmLabel={t("delete")}
          pending={remove.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            remove.mutate();
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog !== null && typeof dialog === "object" ? (
        <ReasonDialog<PlanChangeReason>
          title={t("changeReason.title")}
          description={t("changeReason.body")}
          icon={PencilIcon}
          submitLabel={t("changeReason.confirm")}
          options={PLAN_REASONS.map((value) => ({ value, label: tr(value) }))}
          pending={link.isPending}
          error={error}
          onConfirm={(reason) => {
            setError(null);
            link.mutate({ ...dialog, reason });
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </div>
  );
}
