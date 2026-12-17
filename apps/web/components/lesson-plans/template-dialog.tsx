"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ArrowDownIcon, ArrowUpIcon, LayoutListIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { LocalizedInputs } from "@/components/school/localized-fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { attemptFor, keepAttemptAfter, type Attempt } from "@/lib/console/idempotency";
import { createTemplate, lpk } from "@/lib/lesson-plans/queries";
import {
  buildTemplateBody,
  DEFAULT_MAX_LENGTH,
  emptyTemplateDraft,
  draftFromTemplate,
  FIELD_TYPES,
  moveField,
  newFieldDraft,
  normalizeCode,
  TEMPLATE_LIMITS,
  templateProblems,
  type FieldDraft,
  type TemplateDraft,
  type TemplateProblem,
} from "@/lib/lesson-plans/setup";
import { LEVELS, type Template } from "@/lib/lesson-plans/types";
import { ApiRequestError } from "@/lib/api-error";

export type TemplateDialogMode = { kind: "new" } | { kind: "version"; from: Template } | { kind: "copy"; from: Template };

/**
 * A new format of the school, the next version of one of its own, or a copy of another as a new format. A format is data:
 * the sections are an ordered list with a type, whether a submission needs it, a length limit and a heading in each of the
 * school's languages. Nothing is ever edited in place (the API keeps every version), so saving makes a new version.
 */
export function TemplateDialog({ mode, onClose }: { mode: TemplateDialogMode; onClose: () => void }) {
  const t = useTranslations("school.lessonPlans.setup.dialog");
  const tl = useTranslations("school.lessonPlans.levels");
  const tp = useTranslations("school.lessonPlans.setup.problems");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const languages = school.country.languageCodes;
  const [draft, setDraft] = useState<TemplateDraft>(() => (mode.kind === "new" ? emptyTemplateDraft() : draftFromTemplate(mode.from, mode.kind)));
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const attempt = useRef<Attempt | null>(null);
  const set = (patch: Partial<TemplateDraft>) => setDraft((prev) => ({ ...prev, ...patch }));
  const setField = (id: number, patch: Partial<FieldDraft>) =>
    setDraft((prev) => ({ ...prev, fields: prev.fields.map((f) => (f.id === id ? { ...f, ...patch } : f)) }));

  const problems = templateProblems(draft);
  const has = (kind: TemplateProblem["kind"], id?: number) => showProblems && problems.some((p) => p.kind === kind && (id === undefined || ("fieldId" in p && p.fieldId === id)));
  const message = (kind: TemplateProblem["kind"], id?: number) => (has(kind, id) ? tp(kind, { max: TEMPLATE_LIMITS.label, fields: TEMPLATE_LIMITS.fieldsMax, length: TEMPLATE_LIMITS.maxLengthMax }) : null);

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const body = buildTemplateBody(draft);
      attempt.current = attemptFor(attempt.current, JSON.stringify(body));
      return createTemplate(school.id, body, attempt.current.key);
    },
    onSuccess: async () => {
      attempt.current = null;
      await queryClient.invalidateQueries({ queryKey: lpk.templatesRoot(school.id) });
      toast.success(t("saved"));
      onClose();
    },
    onError: (caught) => {
      if (!keepAttemptAfter(caught instanceof ApiRequestError ? caught.status : undefined)) attempt.current = null;
      setError(errorMessage(caught, t("failed")));
    },
  });

  const title = mode.kind === "version" ? t("titleVersion") : mode.kind === "copy" ? t("titleCopy") : t("titleNew");
  const help = mode.kind === "version" ? t("helpVersion", { version: mode.from.templateVersion + 1 }) : t("help");

  return (
    <FormDialog
      title={title}
      description={help}
      icon={LayoutListIcon}
      submitLabel={mode.kind === "version" ? t("submitVersion") : t("submit")}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (problems.length > 0) {
          setShowProblems(true);
          return;
        }
        save.mutate();
      }}
      onClose={onClose}
      className="sm:max-w-2xl"
    >
      <div className="flex flex-col gap-4" data-testid="lesson-plan-template-form">
        <FormField label={t("code")} hint={draft.locked ? t("codeLocked") : t("codeHint")} error={message("code")}>
          {(props) => (
            <Input
              {...props}
              value={draft.code}
              disabled={draft.locked}
              onChange={(e) => set({ code: normalizeCode(e.target.value) })}
              maxLength={TEMPLATE_LIMITS.codeMax}
              autoComplete="off"
              spellCheck={false}
              dir="ltr"
            />
          )}
        </FormField>
        <SelectField
          label={t("level")}
          value={draft.planLevel}
          disabled={draft.locked}
          onChange={(value) => set({ planLevel: value as TemplateDraft["planLevel"] })}
          options={LEVELS.map((value) => ({ value, label: tl(value) }))}
        />
        <LocalizedInputs
          languages={languages}
          values={draft.names}
          onChange={(names) => set({ names })}
          label={(language) => t("name", { language })}
          maxLength={TEMPLATE_LIMITS.label}
          error={message("name") ?? message("nameTooLong")}
          hint={t("nameHint")}
        />

        <fieldset className="flex flex-col gap-3">
          <legend className="text-base font-semibold">{t("sections")}</legend>
          <p className="text-sm text-muted-foreground">{t("sectionsHelp")}</p>
          {message("noFields") ?? message("tooManyFields") ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {message("noFields") ?? message("tooManyFields")}
            </p>
          ) : null}
          <ol className="flex flex-col gap-3">
            {draft.fields.map((field, index) => (
              <SectionCard
                key={field.id}
                index={index}
                count={draft.fields.length}
                field={field}
                languages={languages}
                labelError={message("label", field.id) ?? message("labelTooLong", field.id)}
                lengthError={message("maxLength", field.id)}
                onChange={(patch) => setField(field.id, patch)}
                onMove={(by) => set({ fields: moveField(draft.fields, index, by) })}
                onRemove={() => set({ fields: draft.fields.filter((f) => f.id !== field.id) })}
              />
            ))}
          </ol>
          <Button
            type="button"
            variant="outline"
            className="min-h-11 self-start"
            disabled={draft.fields.length >= TEMPLATE_LIMITS.fieldsMax}
            onClick={() => set({ fields: [...draft.fields, newFieldDraft(draft.fields.map((f) => f.key))] })}
            data-testid="lesson-plan-template-add-section"
          >
            <PlusIcon aria-hidden />
            {t("addSection")}
          </Button>
        </fieldset>
      </div>
    </FormDialog>
  );
}

function SectionCard({
  index,
  count,
  field,
  languages,
  labelError,
  lengthError,
  onChange,
  onMove,
  onRemove,
}: {
  index: number;
  count: number;
  field: FieldDraft;
  languages: readonly string[];
  labelError: string | null;
  lengthError: string | null;
  onChange: (patch: Partial<FieldDraft>) => void;
  onMove: (by: -1 | 1) => void;
  onRemove: () => void;
}) {
  const t = useTranslations("school.lessonPlans.setup.dialog");
  const number = index + 1;
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="lesson-plan-template-section">
      <div className="flex items-center gap-2">
        <h3 className="min-w-0 flex-1 text-sm font-semibold">{t("section", { number })}</h3>
        <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("moveUp", { number })} disabled={index === 0} onClick={() => onMove(-1)}>
          <ArrowUpIcon aria-hidden />
        </Button>
        <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("moveDown", { number })} disabled={index === count - 1} onClick={() => onMove(1)}>
          <ArrowDownIcon aria-hidden />
        </Button>
        <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("remove", { number })} disabled={count === 1} onClick={onRemove}>
          <Trash2Icon aria-hidden />
        </Button>
      </div>
      <LocalizedInputs
        languages={languages}
        values={field.labels}
        onChange={(labels) => onChange({ labels })}
        label={(language) => t("heading", { number, language })}
        maxLength={TEMPLATE_LIMITS.label}
        error={labelError}
      />
      <div className="grid gap-3 sm:grid-cols-2">
        <SelectField
          label={t("type", { number })}
          value={field.type}
          // a default length for the new type, unless the person already chose another
          onChange={(value) => {
            const type = value as FieldDraft["type"];
            onChange({ type, maxLength: field.maxLength === String(DEFAULT_MAX_LENGTH[field.type]) ? String(DEFAULT_MAX_LENGTH[type]) : field.maxLength });
          }}
          options={FIELD_TYPES.map((value) => ({ value, label: t(`types.${value}`) }))}
        />
        <FormField label={field.type === "ACTIVITIES" ? t("maxLengthActivity", { number }) : t("maxLength", { number })} error={lengthError}>
          {(props) => <Input {...props} inputMode="numeric" value={field.maxLength} onChange={(e) => onChange({ maxLength: e.target.value.replace(/\D/g, "").slice(0, 5) })} dir="ltr" />}
        </FormField>
      </div>
      <CheckboxField label={t("required", { number })} checked={field.required} onChange={(required) => onChange({ required })} hint={t("requiredHint")} />
    </li>
  );
}
