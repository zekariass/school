"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { PlusIcon, ScaleIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import {
  COMPONENT_TYPES,
  emptyComponent,
  initialPlanForm,
  MAX_COMPONENT_NAME,
  MAX_COMPONENTS,
  MAX_DROP,
  PLAN_REASONS,
  planCreateBody,
  planFormFrom,
  planProblems,
  planUpdateBody,
  weightPreview,
  type ComponentForm,
  type PlanFormState,
  type PlanProblem,
} from "@/lib/grading/plan";
import { createPlan, gk, updatePlan } from "@/lib/grading/queries";
import type { ComponentType, Plan, PlanChangeReason } from "@/lib/grading/types";
import { useSchemes } from "./use-grading";

export type PlanFormMode = { kind: "create"; subjectId: string; periodId: string } | { kind: "edit"; plan: Plan };

/**
 * A plan's components: their share of the period grade, the marks they stand for and how many lowest marks are dropped. A plan
 * whose marks are entered (LOCKED) is changed only with a reason. The API checks the rest and its refusal is shown as it is.
 */
export function PlanFormDialog({ schoolId, classId, mode, onClose }: { schoolId: string; classId: string; mode: PlanFormMode; onClose: () => void }) {
  const t = useTranslations("school.grading.plan.form");
  const tp = useTranslations("school.grading.plan.form.problems");
  const tt = useTranslations("school.grading.plan.componentTypes");
  const tr = useTranslations("school.grading.plan.reasons");
  const queryClient = useQueryClient();
  const editing = mode.kind === "edit";
  const locked = mode.kind === "edit" && mode.plan.status === "LOCKED";
  const [state, setState] = useState<PlanFormState>(() => (mode.kind === "edit" ? planFormFrom(mode.plan) : initialPlanForm()));
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);
  const schemes = useSchemes(schoolId);
  const problems = planProblems(state, { reasonRequired: locked });
  const msg = (...which: PlanProblem[]) => {
    const found = showProblems ? problems.find((p) => which.includes(p)) : undefined;
    return found ? tp(found, { max: MAX_COMPONENT_NAME, components: MAX_COMPONENTS, drop: MAX_DROP }) : null;
  };
  const set = (patch: Partial<PlanFormState>) => setState((prev) => ({ ...prev, ...patch }));
  const setComponent = (index: number, patch: Partial<ComponentForm>) =>
    setState((prev) => ({ ...prev, components: prev.components.map((c, i) => (i === index ? { ...c, ...patch } : c)) }));

  const save = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (mode.kind === "edit") return updatePlan(schoolId, classId, mode.plan.id, planUpdateBody(state, mode.plan));
      const body = planCreateBody(mode.subjectId, mode.periodId, state);
      const fingerprint = JSON.stringify(body);
      if (!key.current || key.current.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
      return createPlan(schoolId, classId, body, key.current.key);
    },
    onSuccess: async () => {
      key.current = null;
      toast.success(t(editing ? "saved" : "created"));
      await queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) });
      onClose();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  return (
    <FormDialog
      title={t(editing ? "editTitle" : "newTitle")}
      description={t("help")}
      icon={ScaleIcon}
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
      <div className="flex flex-col gap-4" data-testid="plan-form">
        <fieldset className="flex flex-col gap-3">
          <legend className="text-sm font-medium">{t("components")}</legend>
          <ul className="flex flex-col gap-3">
            {state.components.map((component, index) => (
              <li key={component.id ?? `new-${index}`} className="grid grid-cols-2 items-end gap-2 rounded-2xl border p-3 sm:grid-cols-[2fr_1.5fr_1fr_1fr_1fr_auto]" data-testid="plan-component-row">
                <FormField label={t("name")} className="col-span-2 sm:col-span-1">
                  {(props) => <Input {...props} value={component.name} maxLength={MAX_COMPONENT_NAME} onChange={(e) => setComponent(index, { name: e.target.value })} />}
                </FormField>
                <SelectField
                  label={t("type")}
                  value={component.componentType}
                  onChange={(v) => setComponent(index, { componentType: v as ComponentType })}
                  options={COMPONENT_TYPES.map((value) => ({ value, label: tt(value) }))}
                  className="col-span-2 sm:col-span-1"
                />
                <FormField label={t("weight")}>
                  {(props) => <Input {...props} inputMode="decimal" value={component.weightPct} onChange={(e) => setComponent(index, { weightPct: e.target.value })} />}
                </FormField>
                <FormField label={t("max")}>
                  {(props) => <Input {...props} inputMode="decimal" value={component.maxScore} onChange={(e) => setComponent(index, { maxScore: e.target.value })} />}
                </FormField>
                <FormField label={t("drop")}>
                  {(props) => <Input {...props} inputMode="numeric" value={component.dropLowestN} onChange={(e) => setComponent(index, { dropLowestN: e.target.value })} />}
                </FormField>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon"
                  aria-label={t("remove", { number: index + 1 })}
                  onClick={() => set({ components: state.components.filter((_, i) => i !== index) })}
                >
                  <Trash2Icon aria-hidden />
                </Button>
              </li>
            ))}
          </ul>
          <div className="flex flex-wrap items-center gap-3">
            <Button type="button" variant="outline" onClick={() => set({ components: [...state.components, emptyComponent()] })} disabled={state.components.length >= MAX_COMPONENTS}>
              <PlusIcon aria-hidden />
              {t("add")}
            </Button>
            <p className="text-sm text-muted-foreground" role="status">
              {t("weightSoFar", { total: weightPreview(state) })}
            </p>
          </div>
          {msg("noComponents", "tooMany", "name", "weight", "max", "drop") ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {msg("noComponents", "tooMany", "name", "weight", "max", "drop")}
            </p>
          ) : null}
        </fieldset>

        <SelectField
          label={t("scheme")}
          value={state.gradingSchemeId}
          onChange={(gradingSchemeId) => set({ gradingSchemeId })}
          options={(schemes.data ?? []).filter((s) => !s.template).map((s) => ({ value: s.id, label: s.name }))}
          noneLabel={t("defaultScheme")}
          hint={t("schemeHint")}
        />

        {locked ? (
          <SelectField
            label={t("reason")}
            value={state.reasonCode}
            onChange={(v) => set({ reasonCode: v as PlanChangeReason })}
            options={PLAN_REASONS.map((value) => ({ value, label: tr(value) }))}
            placeholder={t("chooseReason")}
            hint={t("reasonHint")}
            error={msg("reason")}
          />
        ) : null}
      </div>
    </FormDialog>
  );
}
