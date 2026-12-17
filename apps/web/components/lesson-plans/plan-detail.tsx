"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ArchiveIcon, ArrowLeftIcon, NotebookPenIcon, PencilIcon, SendIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatDate } from "@/components/calendar-preference";
import { ProblemNotice } from "@/components/console/problem-notice";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { pageContainerClass, PageHeader } from "@/components/school/page-header";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Link, useRouter } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { pickText } from "@/lib/curriculum/text";
import { errorMessage } from "@/lib/console/errors";
import { startsNewRevision } from "@/lib/lesson-plans/access";
import { missingRequired, problemSections } from "@/lib/lesson-plans/content";
import { lessonPlanPath, lessonPlansPath } from "@/lib/lesson-plans/paths";
import { planWhen } from "@/lib/lesson-plans/plan";
import { archivePlan, deletePlan, lpk, submitPlan } from "@/lib/lesson-plans/queries";
import type { Plan } from "@/lib/lesson-plans/types";
import { LevelBadge, SampleNotice, StatusBadge } from "./badges";
import { LessonPlansGate } from "./gate";
import { PlanHistory } from "./history";
import { ObjectivesSection, ResourcesSection, type BeforeChange } from "./links";
import { PlanContentView } from "./plan-content";
import { PlanEditor } from "./plan-editor";
import { PrintPlanButton } from "./print-button";
import { ReviewPanel } from "./review-panel";
import { usePeriods, usePlan } from "./use-lesson-plans";

export function PlanDetail({ planId }: { planId: string }) {
  return (
    <div className={pageContainerClass("narrow")}>
      <LessonPlansGate>{() => <PlanScreen planId={planId} />}</LessonPlansGate>
    </div>
  );
}

function PlanScreen({ planId }: { planId: string }) {
  const t = useTranslations("school.lessonPlans.detail");
  const { school } = useSchool();
  const detail = usePlan(planId);
  // The plan stays on screen when a re-read fails, so nothing typed below is lost.
  if (!detail.data) {
    if (!detail.isError) return <LoadingRows rows={4} />;
    if (detail.error instanceof ApiRequestError && detail.error.status === 404) return <NothingHere homeHref={lessonPlansPath(school.slug)} />;
    return <ErrorNotice message={errorMessage(detail.error, t("failed"))} onRetry={() => void detail.refetch()} />;
  }
  return <PlanPage plan={detail.data} onReload={() => detail.refetch()} />;
}

type Dialogs = "submit" | "archive" | "delete" | null;

export function PlanPage({ plan, onReload }: { plan: Plan; onReload: () => Promise<unknown> }) {
  const t = useTranslations("school.lessonPlans.detail");
  const locale = useLocale();
  const { school } = useSchool();
  const router = useRouter();
  const queryClient = useQueryClient();
  const formatDate = useFormatDate();
  const summary = plan.plan;
  const planId = summary.id;
  const [editing, setEditing] = useState(false);
  const [pendingChange, setPendingChange] = useState<{ run: () => void } | null>(null);
  const [dialog, setDialog] = useState<Dialogs>(null);
  const [error, setError] = useState<unknown>(null);
  const [comment, setComment] = useState("");
  const periods = usePeriods(summary.academicPeriodId ? summary.academicYearId : undefined);
  const period = periods.data?.find((p) => p.id === summary.academicPeriodId);
  const when = planWhen(summary);

  /** A change after a submission starts a new draft revision: say so before the person starts. */
  const beforeChange: BeforeChange = (run) => {
    if (startsNewRevision(summary.status)) setPendingChange({ run });
    else run();
  };

  const done = async (updated: Plan, message: string) => {
    queryClient.setQueryData(lpk.plan(school.id, planId), updated);
    setDialog(null);
    setError(null);
    toast.success(message);
    await queryClient.invalidateQueries({ queryKey: lpk.lists(school.id) });
  };
  const failed = (caught: unknown) => {
    setDialog(null);
    setError(caught);
  };

  const submit = useMutation({ gcTime: 0, mutationFn: () => submitPlan(school.id, planId), onSuccess: (p) => done(p, t("submitted")), onError: failed });
  const archive = useMutation({ gcTime: 0, mutationFn: () => archivePlan(school.id, planId), onSuccess: (p) => done(p, t("archived")), onError: failed });
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => deletePlan(school.id, planId),
    onSuccess: async () => {
      setDialog(null);
      toast.success(t("deleted"));
      await queryClient.invalidateQueries({ queryKey: lpk.lists(school.id) });
      router.push(lessonPlansPath(school.slug));
      queryClient.removeQueries({ queryKey: lpk.plan(school.id, planId) });
    },
    onError: failed,
  });

  const missing = missingRequired(plan.template.fields, plan.content);
  const refused = problemSections(error);
  const refusedNames = plan.template.fields.filter((f) => refused.includes(f.key)).map((f) => pickText(f.label, locale));
  const facts = [
    summary.className,
    summary.subjectName,
    period?.name,
    when ? (when.kind === "week" ? t("weekOf", { date: formatDate(when.date) }) : formatDate(when.date)) : null,
    summary.ownerName ? t("by", { name: summary.ownerName }) : null,
  ].filter(Boolean);

  const actions = editing ? null : (
    <>
      <PrintPlanButton planId={planId} />
      {plan.actions.canEdit ? (
        <Button type="button" variant="outline" className="min-h-11" onClick={() => beforeChange(() => setEditing(true))} data-testid="lesson-plan-edit">
          <PencilIcon aria-hidden />
          {t("edit")}
        </Button>
      ) : null}
      {plan.actions.canSubmit ? (
        <Button
          type="button"
          className="min-h-11"
          onClick={() => {
            setError(null);
            setDialog("submit");
          }}
          data-testid="lesson-plan-submit"
        >
          <SendIcon aria-hidden />
          {t("submit")}
        </Button>
      ) : null}
      {plan.actions.canArchive ? (
        <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog("archive")} data-testid="lesson-plan-archive">
          <ArchiveIcon aria-hidden />
          {t("archive")}
        </Button>
      ) : null}
      {plan.actions.canDelete ? (
        <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog("delete")} data-testid="lesson-plan-delete">
          <Trash2Icon aria-hidden />
          {t("delete")}
        </Button>
      ) : null}
    </>
  );

  return (
    <>
      <Link href={lessonPlansPath(school.slug)} className="inline-flex min-h-11 w-fit items-center gap-1.5 text-sm font-medium text-primary underline-offset-2 hover:underline">
        <ArrowLeftIcon className="size-4" aria-hidden />
        {t("back")}
      </Link>
      <PageHeader icon={NotebookPenIcon} title={summary.title} description={facts.join(" · ")} actions={actions} />
      <div className="flex flex-wrap items-center gap-2 text-sm">
        <LevelBadge level={summary.planLevel} />
        <StatusBadge status={summary.status} />
        <span className="text-muted-foreground">{t("revision", { number: summary.revision })}</span>
        <span className="text-muted-foreground">{t("format", { name: pickText(plan.template.name, locale) })}</span>
        {summary.parentPlanId ? (
          <Link href={lessonPlanPath(school.slug, summary.parentPlanId)} className="inline-flex min-h-11 items-center font-medium text-primary underline-offset-2 hover:underline">
            {t("parent")}
          </Link>
        ) : null}
      </div>
      {plan.template.sample ? <SampleNotice /> : null}

      {error ? (
        <div className="flex flex-col gap-1">
          <ProblemNotice error={error} fallback={t("actionFailed")} />
          {refusedNames.length > 0 ? <p className="text-sm text-destructive">{t("missing", { sections: refusedNames.join(", ") })}</p> : null}
        </div>
      ) : null}
      {!editing && plan.actions.canSubmit && missing.length > 0 ? (
        <p role="status" className="text-sm text-muted-foreground" data-testid="lesson-plan-missing">
          {t("missing", { sections: missing.map((f) => pickText(f.label, locale)).join(", ") })}
        </p>
      ) : null}

      {editing ? (
        <PlanEditor plan={plan} onReload={onReload} onClose={() => setEditing(false)} />
      ) : (
        <>
          <PlanContentView fields={plan.template.fields} content={plan.content} />
          <ObjectivesSection plan={plan} beforeChange={beforeChange} />
          <ResourcesSection plan={plan} beforeChange={beforeChange} />
          {plan.actions.canReview || comment !== "" ? <ReviewPanel plan={plan} comment={comment} onComment={setComment} onReload={onReload} /> : null}
          <PlanHistory plan={plan} />
        </>
      )}

      {pendingChange ? (
        <ConfirmDialog
          destructive={false}
          title={t("newRevisionTitle")}
          description={t(summary.status === "SUBMITTED" ? "newRevisionSubmitted" : "newRevisionDecided")}
          confirmLabel={t("newRevisionConfirm")}
          onConfirm={() => {
            const { run } = pendingChange;
            setPendingChange(null);
            run();
          }}
          onClose={() => setPendingChange(null)}
        />
      ) : null}
      {dialog === "submit" ? (
        <ConfirmDialog
          destructive={false}
          title={t("submitTitle")}
          description={t("submitBody")}
          confirmLabel={t("submit")}
          pending={submit.isPending}
          onConfirm={() => submit.mutate()}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === "archive" ? (
        <ConfirmDialog title={t("archiveTitle")} description={t("archiveBody")} confirmLabel={t("archive")} pending={archive.isPending} onConfirm={() => archive.mutate()} onClose={() => setDialog(null)} />
      ) : null}
      {dialog === "delete" ? (
        <ConfirmDialog title={t("deleteTitle")} description={t("deleteBody")} confirmLabel={t("delete")} pending={remove.isPending} onConfirm={() => remove.mutate()} onClose={() => setDialog(null)} />
      ) : null}
    </>
  );
}
