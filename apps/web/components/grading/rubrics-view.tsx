"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ListChecksIcon, PencilIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { createRubric, deleteRubric, gk, updateRubric } from "@/lib/grading/queries";
import {
  emptyCriterion,
  emptyLevel,
  initialRubric,
  MAX_CRITERIA,
  MAX_LEVELS,
  MAX_NAME,
  MIN_LEVELS,
  rubricBody,
  rubricFormFrom,
  rubricMaxPoints,
  rubricProblems,
  type RubricFormState,
  type RubricProblem,
} from "@/lib/grading/scheme";
import type { Rubric } from "@/lib/grading/types";
import { useRubrics } from "./use-grading";

type Dialog = { kind: "new" } | { kind: "edit"; rubric: Rubric } | { kind: "delete"; rubric: Rubric } | null;

/**
 * The rubrics a school's teachers grade with: criteria, each with levels worth points. A rubric is private to its owner or shared
 * with the school's teachers; one an assessment already uses can no longer change (the API's 409 is shown). Buttons follow the
 * API's `mine` and `inUse` flags.
 */
export function RubricsView() {
  const t = useTranslations("school.grading.rubrics");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const rubrics = useRubrics(school.id);
  const [dialog, setDialog] = useState<Dialog>(null);
  const [error, setError] = useState<string | null>(null);

  const remove = useMutation({
    gcTime: 0,
    mutationFn: (id: string) => deleteRubric(school.id, id),
    onSuccess: async () => {
      toast.success(t("deleted"));
      setDialog(null);
      await queryClient.invalidateQueries({ queryKey: gk.rubrics(school.id) });
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  if (rubrics.isPending) return <LoadingRows rows={3} />;
  if (rubrics.isError) return <ErrorNotice message={errorMessage(rubrics.error, t("loadFailed"))} onRetry={() => void rubrics.refetch()} />;

  return (
    <div className="flex flex-col gap-4" data-testid="rubrics-view">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-sm text-muted-foreground">{t("help")}</p>
        <Button type="button" onClick={() => { setError(null); setDialog({ kind: "new" }); }} data-testid="rubric-new">
          <PlusIcon aria-hidden />
          {t("new")}
        </Button>
      </div>
      {rubrics.data.length === 0 ? (
        <EmptyNotice icon={ListChecksIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <ul className="grid gap-3 md:grid-cols-2">
          {rubrics.data.map((rubric) => (
            <li key={rubric.id}>
              <Card className="h-full shadow-sm" data-testid="rubric-card">
                <CardContent className="flex h-full flex-col gap-3 p-4">
                  <div className="flex flex-wrap items-center gap-2">
                    <h3 className="text-base font-bold">{rubric.title}</h3>
                    <Badge variant="outline">{t(`visibility.${rubric.visibility}`)}</Badge>
                    {rubric.inUse ? <Badge variant="secondary">{t("inUse")}</Badge> : null}
                  </div>
                  {rubric.description ? <p className="text-sm text-muted-foreground">{rubric.description}</p> : null}
                  <p className="text-sm">{t("summary", { criteria: rubric.criteria.length, points: rubric.maxPoints })}</p>
                  <ul className="flex flex-col gap-1 text-sm">
                    {rubric.criteria.map((c) => (
                      <li key={c.id}>
                        <span className="font-medium">{c.title}</span>
                        <span className="ms-2 text-muted-foreground">{c.levels.map((l) => `${l.label} ${l.points}`).join(" · ")}</span>
                      </li>
                    ))}
                  </ul>
                  {rubric.mine ? (
                    <div className="mt-auto flex flex-wrap gap-2 pt-1">
                      <Button type="button" variant="outline" size="sm" onClick={() => { setError(null); setDialog({ kind: "edit", rubric }); }}>
                        <PencilIcon aria-hidden />
                        {t("edit")}
                      </Button>
                      <Button type="button" variant="ghost" size="sm" onClick={() => { setError(null); setDialog({ kind: "delete", rubric }); }}>
                        <Trash2Icon aria-hidden />
                        {t("delete")}
                      </Button>
                    </div>
                  ) : null}
                </CardContent>
              </Card>
            </li>
          ))}
        </ul>
      )}
      {dialog?.kind === "new" ? <RubricFormDialog schoolId={school.id} mode={{ kind: "create" }} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "edit" ? <RubricFormDialog schoolId={school.id} mode={{ kind: "edit", rubric: dialog.rubric }} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "delete" ? (
        <ConfirmDialog
          title={t("confirmDelete.title")}
          description={t("confirmDelete.body")}
          confirmLabel={t("confirmDelete.confirm")}
          pending={remove.isPending}
          error={error}
          onConfirm={() => { setError(null); remove.mutate(dialog.rubric.id); }}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </div>
  );
}

function RubricFormDialog({ schoolId, mode, onClose }: { schoolId: string; mode: { kind: "create" } | { kind: "edit"; rubric: Rubric }; onClose: () => void }) {
  const t = useTranslations("school.grading.rubrics.form");
  const tp = useTranslations("school.grading.rubrics.form.problems");
  const tv = useTranslations("school.grading.rubrics.visibility");
  const queryClient = useQueryClient();
  const editing = mode.kind === "edit";
  const [state, setState] = useState<RubricFormState>(() => (mode.kind === "edit" ? rubricFormFrom(mode.rubric) : initialRubric()));
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef(newIdempotencyKey());
  const problems = rubricProblems(state);
  const set = (patch: Partial<RubricFormState>) => setState((prev) => ({ ...prev, ...patch }));
  const setCriterion = (index: number, patch: Partial<RubricFormState["criteria"][number]>) => set({ criteria: state.criteria.map((c, i) => (i === index ? { ...c, ...patch } : c)) });
  const setLevel = (ci: number, li: number, patch: Partial<RubricFormState["criteria"][number]["levels"][number]>) =>
    setCriterion(ci, { levels: state.criteria[ci]!.levels.map((l, i) => (i === li ? { ...l, ...patch } : l)) });
  const shown = showProblems ? problems : [];
  const problemText = (p: RubricProblem) => tp(p, { max: MAX_NAME, criteria: MAX_CRITERIA, min: MIN_LEVELS, levels: MAX_LEVELS });

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => (mode.kind === "edit" ? updateRubric(schoolId, mode.rubric.id, rubricBody(state)) : createRubric(schoolId, rubricBody(state), key.current)),
    onSuccess: async () => {
      toast.success(t(editing ? "saved" : "created"));
      await queryClient.invalidateQueries({ queryKey: gk.rubrics(schoolId) });
      onClose();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  return (
    <FormDialog
      title={t(editing ? "editTitle" : "newTitle")}
      description={editing && mode.rubric.inUse ? t("inUseHelp") : t("help")}
      icon={ListChecksIcon}
      submitLabel={t("save")}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (problems.length > 0) return setShowProblems(true);
        save.mutate();
      }}
      onClose={onClose}
      className="sm:max-w-3xl"
    >
      <div className="flex flex-col gap-4" data-testid="rubric-form">
        <FormField label={t("title")} error={shown.includes("titleRequired") || shown.includes("titleTooLong") ? problemText(shown.includes("titleRequired") ? "titleRequired" : "titleTooLong") : null}>
          {(props) => <Input {...props} value={state.title} maxLength={MAX_NAME} onChange={(e) => set({ title: e.target.value })} data-testid="rubric-title" />}
        </FormField>
        <FormField label={t("description")}>{(props) => <Textarea {...props} rows={2} value={state.description} onChange={(e) => set({ description: e.target.value })} />}</FormField>
        <SelectField
          label={t("visibility")}
          value={state.visibility}
          onChange={(v) => set({ visibility: v as RubricFormState["visibility"] })}
          options={(["PRIVATE", "SCHOOL"] as const).map((value) => ({ value, label: tv(value) }))}
          hint={t("visibilityHint")}
        />

        <div className="flex flex-col gap-3">
          {state.criteria.map((criterion, ci) => (
            <fieldset key={ci} className="flex flex-col gap-3 rounded-2xl border p-3" data-testid="criterion-row">
              <legend className="px-1 text-sm font-semibold">{t("criterion", { number: ci + 1 })}</legend>
              <div className="grid gap-3 sm:grid-cols-[2fr_1fr_auto] sm:items-end">
                <FormField label={t("criterionTitle")}>{(props) => <Input {...props} value={criterion.title} onChange={(e) => setCriterion(ci, { title: e.target.value })} />}</FormField>
                <FormField label={t("weight")}>{(props) => <Input {...props} inputMode="decimal" value={criterion.weight} onChange={(e) => setCriterion(ci, { weight: e.target.value })} />}</FormField>
                <Button type="button" variant="ghost" size="icon" aria-label={t("removeCriterion", { number: ci + 1 })} disabled={state.criteria.length <= 1} onClick={() => set({ criteria: state.criteria.filter((_, i) => i !== ci) })}>
                  <Trash2Icon aria-hidden />
                </Button>
              </div>
              <ul className="flex flex-col gap-2">
                {criterion.levels.map((level, li) => (
                  <li key={li} className="grid grid-cols-[2fr_1fr_auto] items-end gap-2" data-testid="level-row">
                    <FormField label={t("levelLabel", { number: li + 1 })}>{(props) => <Input {...props} value={level.label} onChange={(e) => setLevel(ci, li, { label: e.target.value })} />}</FormField>
                    <FormField label={t("levelPoints")}>{(props) => <Input {...props} inputMode="decimal" value={level.points} onChange={(e) => setLevel(ci, li, { points: e.target.value })} />}</FormField>
                    <Button type="button" variant="ghost" size="icon" aria-label={t("removeLevel", { number: li + 1, criterion: ci + 1 })} disabled={criterion.levels.length <= MIN_LEVELS} onClick={() => setCriterion(ci, { levels: criterion.levels.filter((_, i) => i !== li) })}>
                      <Trash2Icon aria-hidden />
                    </Button>
                  </li>
                ))}
              </ul>
              <Button type="button" variant="outline" size="sm" className="self-start" disabled={criterion.levels.length >= MAX_LEVELS} onClick={() => setCriterion(ci, { levels: [...criterion.levels, emptyLevel()] })}>
                <PlusIcon aria-hidden />
                {t("addLevel")}
              </Button>
            </fieldset>
          ))}
          <Button type="button" variant="outline" className="self-start" disabled={state.criteria.length >= MAX_CRITERIA} onClick={() => set({ criteria: [...state.criteria, emptyCriterion()] })} data-testid="criterion-add">
            <PlusIcon aria-hidden />
            {t("addCriterion")}
          </Button>
        </div>

        {shown.filter((p) => p !== "titleRequired" && p !== "titleTooLong").map((p) => (
          <p key={p} role="alert" className="text-sm font-medium text-destructive">
            {problemText(p)}
          </p>
        ))}
        <p className="text-sm font-semibold" aria-live="polite">
          {t("maxPoints", { points: rubricMaxPoints(state) })}
        </p>
      </div>
    </FormDialog>
  );
}
