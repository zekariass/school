"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ArrowDownIcon, ArrowUpIcon, Loader2Icon, PlusIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { ProblemNotice } from "@/components/console/problem-notice";
import { useUnsavedGuard } from "@/components/messaging/use-unsaved-guard";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormCard } from "@/components/school/form-card";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { pickText } from "@/lib/curriculum/text";
import { hasProblemCode } from "@/lib/console/errors";
import { contentProblems, formFromContent, newRow, problemSections, totalMinutes, type ActivityRow, type SectionProblem } from "@/lib/lesson-plans/content";
import { startsNewRevision } from "@/lib/lesson-plans/access";
import { buildOverwriteBody, buildUpdateBody, parentLevel, titleProblem, type EditState, type Stored } from "@/lib/lesson-plans/plan";
import { lpk, updatePlan } from "@/lib/lesson-plans/queries";
import { LIMITS, type Plan, type TemplateField, type UpdateRequest } from "@/lib/lesson-plans/types";
import { useParentChoices } from "./use-lesson-plans";

/**
 * The author's editor: the title, the plan one level up, and one card per section of the plan's template. What is typed
 * lives in this component only. It is opened on one version of the plan and does not follow later re-reads, and nothing that
 * fails takes it away: the API's sentence is shown, the sections it names are marked, and after a version conflict the
 * person chooses between saving their text over the newer one and dropping it.
 */
export function PlanEditor({ plan, onClose, onReload }: { plan: Plan; onClose: () => void; onReload: () => Promise<unknown> }) {
  const t = useTranslations("school.lessonPlans.editor");
  const tp = useTranslations("school.lessonPlans.problems");
  const tl = useTranslations("school.lessonPlans.levels");
  const locale = useLocale();
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const fields = plan.template.fields;
  const planId = plan.plan.id;

  const [base] = useState<Stored & { status: Plan["plan"]["status"] }>(() => ({
    title: plan.plan.title,
    parentPlanId: plan.plan.parentPlanId,
    content: plan.content,
    version: plan.version,
    status: plan.plan.status,
  }));
  const [state, setState] = useState<EditState>(() => ({
    title: plan.plan.title,
    parentPlanId: plan.plan.parentPlanId ?? "",
    content: formFromContent(fields, plan.content),
  }));
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [conflict, setConflict] = useState(false);
  const [discarding, setDiscarding] = useState(false);

  const up = parentLevel(plan.plan.planLevel);
  const parents = useParentChoices(up, plan.plan.classId, plan.plan.subjectId);
  const parentOptions = (parents.data?.items ?? [])
    .filter((p) => p.status !== "ARCHIVED" || p.id === state.parentPlanId)
    .map((p) => ({ value: p.id, label: p.title }));
  if (state.parentPlanId && !parentOptions.some((o) => o.value === state.parentPlanId)) {
    parentOptions.push({ value: state.parentPlanId, label: t("currentParent") });
  }

  const dirty = buildUpdateBody(fields, state, base) !== null;
  useUnsavedGuard(dirty, t("leaveWarning"));

  const local = contentProblems(fields, state.content);
  const named = problemSections(error);
  const titleIssue = showProblems ? titleProblem(state.title) : null;

  const save = useMutation({
    gcTime: 0,
    mutationFn: (body: UpdateRequest) => updatePlan(school.id, planId, body),
    onSuccess: async (saved) => {
      queryClient.setQueryData(lpk.plan(school.id, planId), saved);
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: lpk.lists(school.id) });
      onClose();
    },
    onError: async (caught) => {
      setError(caught);
      if (hasProblemCode(caught, "lesson_plan.version_conflict")) {
        setConflict(true);
        await onReload();
      }
    },
  });

  const valid = () => {
    if (titleProblem(state.title) || Object.keys(local).length > 0) {
      setShowProblems(true);
      return false;
    }
    return true;
  };

  function submit() {
    setError(null);
    if (!valid()) return;
    const body = buildUpdateBody(fields, state, base);
    if (!body) return onClose();
    save.mutate(body);
  }

  const setText = (key: string, value: string) => setState((s) => ({ ...s, content: { ...s.content, texts: { ...s.content.texts, [key]: value } } }));
  const setRows = (key: string, rows: ActivityRow[]) => setState((s) => ({ ...s, content: { ...s.content, activities: { ...s.content.activities, [key]: rows } } }));

  const sectionError = (field: TemplateField): string | null => {
    const problem: SectionProblem | undefined = showProblems ? local[field.key] : undefined;
    if (problem) return tp(problem, { max: problem === "tooManyActivities" ? LIMITS.activities : field.maxLength, min: LIMITS.minutesMin, minutes: LIMITS.minutesMax });
    return named.includes(field.key) ? t("sectionRefused") : null;
  };

  return (
    <form
      noValidate
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
      data-testid="lesson-plan-editor"
    >
      {startsNewRevision(base.status) ? (
        <p role="status" className="rounded-2xl border bg-accent p-3 text-sm font-medium text-accent-foreground">
          {t("newRevisionNote")}
        </p>
      ) : null}
      <p className="text-sm text-muted-foreground">{t("learnerNote")}</p>

      <FormCard step={1} title={t("about")}>
        <FormField label={t("planTitle")} error={titleIssue ? tp(titleIssue, { max: LIMITS.title }) : null}>
          {(props) => <Input {...props} value={state.title} onChange={(e) => setState((s) => ({ ...s, title: e.target.value }))} data-testid="lesson-plan-title" />}
        </FormField>
        {up ? (
          <SelectField
            label={t("parent", { level: tl(up) })}
            value={state.parentPlanId}
            onChange={(parentPlanId) => setState((s) => ({ ...s, parentPlanId }))}
            noneLabel={t("noParent")}
            options={parentOptions}
          />
        ) : null}
      </FormCard>

      {fields.map((field, index) => (
        <SectionCard
          key={field.key}
          step={index + 2}
          field={field}
          label={pickText(field.label, locale)}
          error={sectionError(field)}
          text={state.content.texts[field.key] ?? ""}
          rows={state.content.activities[field.key] ?? []}
          onText={(value) => setText(field.key, value)}
          onRows={(rows) => setRows(field.key, rows)}
        />
      ))}

      {conflict ? (
        <div role="alert" className="flex flex-col gap-3 rounded-2xl bg-destructive/10 p-4 text-sm" data-testid="lesson-plan-conflict">
          <p className="font-medium text-destructive">{t("conflict")}</p>
          <div className="flex flex-wrap gap-2">
            <Button
              type="button"
              variant="outline"
              className="min-h-11"
              disabled={save.isPending || plan.version === base.version}
              onClick={() => {
                setError(null);
                setConflict(false);
                if (valid()) save.mutate(buildOverwriteBody(fields, state, plan.version));
              }}
            >
              {t("overwrite")}
            </Button>
            <Button type="button" variant="outline" className="min-h-11" onClick={() => setDiscarding(true)}>
              {t("useLatest")}
            </Button>
          </div>
        </div>
      ) : error ? (
        <ProblemNotice error={error} fallback={t("failed")} />
      ) : showProblems && (Object.keys(local).length > 0 || titleIssue) ? (
        <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {t("checkSections")}
        </p>
      ) : null}

      <div className="flex flex-wrap items-center gap-2">
        <Button type="submit" className="min-h-11" disabled={save.isPending} data-testid="lesson-plan-save">
          {save.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
          {t("save")}
        </Button>
        <Button type="button" variant="outline" className="min-h-11" disabled={save.isPending} onClick={() => (dirty ? setDiscarding(true) : onClose())}>
          {t("cancel")}
        </Button>
      </div>

      {discarding ? (
        <ConfirmDialog title={t("discardTitle")} description={t("discardBody")} confirmLabel={t("discard")} onConfirm={onClose} onClose={() => setDiscarding(false)} />
      ) : null}
    </form>
  );
}

function SectionCard({
  step,
  field,
  label,
  error,
  text,
  rows,
  onText,
  onRows,
}: {
  step: number;
  field: TemplateField;
  label: string;
  error: string | null;
  text: string;
  rows: ActivityRow[];
  onText: (value: string) => void;
  onRows: (rows: ActivityRow[]) => void;
}) {
  const t = useTranslations("school.lessonPlans.editor");
  const errorId = useId();
  const countId = useId();
  const used = [...text.trim()].length;
  const describedBy = field.type === "ACTIVITIES" ? (error ? errorId : undefined) : [countId, error ? errorId : null].filter(Boolean).join(" ");
  const invalid = error ? true : undefined;

  const update = (index: number, patch: Partial<ActivityRow>) => onRows(rows.map((row, i) => (i === index ? { ...row, ...patch } : row)));
  const move = (index: number, delta: -1 | 1) => {
    const next = [...rows];
    const [row] = next.splice(index, 1);
    next.splice(index + delta, 0, row!);
    onRows(next);
  };
  const total = totalMinutes(rows.map((row) => ({ minutes: /^\d+$/.test(row.minutes.trim()) ? Number(row.minutes) : undefined })));

  return (
    <FormCard step={step} title={label} hint={field.required ? t("required") : undefined}>
      {/* No maxLength on the controls: pasted text is never cut off silently; too long is said beside it instead. */}
      {field.type === "TEXT" ? (
        <Input aria-label={label} aria-describedby={describedBy} aria-invalid={invalid} value={text} onChange={(e) => onText(e.target.value)} data-testid={`lesson-plan-input-${field.key}`} />
      ) : field.type === "LONG_TEXT" ? (
        <Textarea aria-label={label} aria-describedby={describedBy} aria-invalid={invalid} rows={5} value={text} onChange={(e) => onText(e.target.value)} data-testid={`lesson-plan-input-${field.key}`} />
      ) : (
        <div className="flex flex-col gap-3" data-testid={`lesson-plan-input-${field.key}`}>
          {rows.map((row, index) => (
            <div key={row.key} className="flex flex-col gap-2 rounded-2xl border p-3 sm:flex-row sm:items-start">
              <Textarea
                aria-label={t("activityDescription", { number: index + 1 })}
                aria-describedby={describedBy}
                aria-invalid={invalid}
                rows={2}
                className="sm:flex-1"
                value={row.description}
                onChange={(e) => update(index, { description: e.target.value })}
              />
              <Input
                aria-label={t("activityMinutes", { number: index + 1 })}
                placeholder={t("minutesPlaceholder")}
                inputMode="numeric"
                className="sm:w-28"
                value={row.minutes}
                onChange={(e) => update(index, { minutes: e.target.value })}
              />
              <div className="flex gap-1">
                <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("moveUp", { number: index + 1 })} disabled={index === 0} onClick={() => move(index, -1)}>
                  <ArrowUpIcon aria-hidden />
                </Button>
                <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("moveDown", { number: index + 1 })} disabled={index === rows.length - 1} onClick={() => move(index, 1)}>
                  <ArrowDownIcon aria-hidden />
                </Button>
                <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("removeActivity", { number: index + 1 })} onClick={() => onRows(rows.filter((_, i) => i !== index))}>
                  <Trash2Icon aria-hidden />
                </Button>
              </div>
            </div>
          ))}
          <div className="flex flex-wrap items-center justify-between gap-2">
            <Button type="button" variant="outline" className="min-h-11" disabled={rows.length >= LIMITS.activities} onClick={() => onRows([...rows, newRow()])}>
              <PlusIcon aria-hidden />
              {t("addActivity")}
            </Button>
            {total > 0 ? <span className="text-sm text-muted-foreground">{t("totalMinutes", { count: total })}</span> : null}
          </div>
        </div>
      )}
      {field.type === "ACTIVITIES" ? null : (
        <p id={countId} className="text-xs text-muted-foreground">
          {t("count", { used, max: field.maxLength })}
        </p>
      )}
      {error ? (
        <p id={errorId} role="alert" className="text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
    </FormCard>
  );
}
