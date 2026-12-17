"use client";

import { LOCALE_CODES, DEFAULT_LOCALE, languageLabel } from "@school/i18n/locales";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArchiveIcon, ArrowDownIcon, ArrowUpIcon, BabyIcon, CalendarClockIcon, FileTextIcon, InfoIcon, PlusIcon, RotateCcwIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Switch } from "@/components/ui/switch";
import { useFormatInstant } from "@/components/calendar-preference";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import { fetchCountries, queryKeys } from "@/lib/console/queries";
import {
  REQUIREMENTS_GC_MS,
  activeRequirements,
  applyPatches,
  canMove,
  createRequirement,
  draftProblems,
  emptyDraft,
  fetchRequirements,
  minorsSwitchDisabled,
  planMove,
  requirementKeys,
  restoreRequirement,
  retireRequirement,
  retiredRequirements,
  suggestCode,
  summarizeRequirements,
  toCreateBody,
  validityPatch,
  type Direction,
  type Requirement,
  type RequirementDraft,
  type RequirementPatch,
} from "@/lib/console/tutor-requirements";
import { useCan } from "./console-context";
import { FormField } from "./form-field";
import { CountrySelect } from "./marketplace-parts";
import { ProblemNotice } from "./problem-notice";
import { SECTION_ICONS } from "./section-icons";
import { EmptyNotice, ErrorNotice, LoadingRows } from "./states";
import { useSubmit } from "./use-submit";

/**
 * `/platform/tutor-requirements` (D51, D58, U-62): what a country asks of a tutor before verification. Per country the requirements are
 * listed in the order tutors see them; a platform administrator adds one, switches each mandatory or not, marks the ones needed before a
 * tutor teaches children, gives a document a validity period (a police clearance expires), moves them up or down and retires one that is
 * no longer asked (never deleted: documents already accepted stay on record, and it can be restored). An edit changes the rule only:
 * verified tutors stay verified and nobody is notified; it applies to the next submission and the next verification. The API refuses what
 * a country must keep (its last mandatory document, a minors rule on a requirement without a document, a code already taken) and its
 * sentence is shown. Needs `platform.tutor_requirements.manage`; the API checks every call again.
 */
export function TutorRequirementsView() {
  const t = useTranslations("console.tutorRequirements");
  const allowed = useCan(P.tutorRequirementsManage);
  if (!allowed) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("narrow")}>
      <PageHeader icon={SECTION_ICONS.tutorRequirements} title={t("title")} description={t("subtitle")} />
      <EffectNotice />
      <Requirements />
    </div>
  );
}

function EffectNotice() {
  const t = useTranslations("console.tutorRequirements");
  return (
    <section aria-labelledby="effect-title" className="flex flex-col gap-2 rounded-2xl bg-accent/60 p-4 text-sm">
      <h2 id="effect-title" className="flex items-center gap-2 font-semibold text-accent-foreground">
        <InfoIcon className="size-4 text-primary" aria-hidden />
        {t("effect.title")}
      </h2>
      <ul className="ml-5 list-disc space-y-1 text-muted-foreground">
        <li>{t("effect.verified")}</li>
        <li>{t("effect.next")}</li>
        <li>{t("effect.minors")}</li>
        <li>{t("effect.lastMandatory")}</li>
        <li>{t("effect.validity")}</li>
        <li>{t("effect.retire")}</li>
      </ul>
    </section>
  );
}

type Dialog = { kind: "add" } | { kind: "retire"; row: Requirement } | null;

function Requirements() {
  const t = useTranslations("console.tutorRequirements");
  const queryClient = useQueryClient();
  const countries = useQuery({ queryKey: queryKeys.countries, queryFn: fetchCountries, staleTime: 600_000 });
  const [chosen, setChosen] = useState("");
  const [dialog, setDialog] = useState<Dialog>(null);
  // The first enabled country until one is chosen: no country is named in code.
  const country = chosen || countries.data?.[0]?.code || "";

  const list = useQuery({
    queryKey: requirementKeys.list(country),
    queryFn: () => fetchRequirements(country),
    enabled: country !== "",
    gcTime: REQUIREMENTS_GC_MS,
    retry: false,
  });

  const save = useSubmit<RequirementPatch[], void>({
    mutationFn: (patches) => applyPatches(country, patches),
    invalidate: [requirementKeys.all],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
  });
  // A failed edit may have changed the first of two rows: always show what the API holds now.
  const run = (patches: RequirementPatch[]) => {
    if (patches.length === 0) return;
    save.mutate(patches, { onError: () => void queryClient.invalidateQueries({ queryKey: requirementKeys.all }) });
  };

  const retire = useSubmit<string, void>({
    mutationFn: async (code) => void (await retireRequirement(country, code)),
    invalidate: [requirementKeys.all],
    successMessage: t("retire.done"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => setDialog(null),
  });
  const restore = useSubmit<string, void>({
    mutationFn: async (code) => void (await restoreRequirement(country, code)),
    invalidate: [requirementKeys.all],
    successMessage: t("restore.done"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
  });

  const all = list.data ?? [];
  const rows = activeRequirements(all);
  const retired = retiredRequirements(all);
  const summary = summarizeRequirements(all);
  const busy = save.isPending || retire.isPending || restore.isPending;

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <CountrySelect value={country} onChange={setChosen} label={t("country")} testId="requirements-country" />
        <Button type="button" onClick={() => setDialog({ kind: "add" })} disabled={country === "" || list.isPending} data-testid="requirement-add">
          <PlusIcon aria-hidden />
          {t("add.button")}
        </Button>
      </div>
      {save.isError ? <ProblemNotice error={save.error} fallback={t("saveFailed")} /> : null}
      {restore.isError ? <ProblemNotice error={restore.error} fallback={t("saveFailed")} /> : null}
      {countries.isError ? <ErrorNotice message={errorMessage(countries.error, t("loadFailed"))} onRetry={() => void countries.refetch()} /> : null}
      {country === "" ? (
        countries.isPending ? <LoadingRows rows={3} /> : null
      ) : list.isPending ? (
        <LoadingRows rows={4} />
      ) : list.isError ? (
        <ErrorNotice message={errorMessage(list.error, t("loadFailed"))} onRetry={() => void list.refetch()} />
      ) : all.length === 0 ? (
        <EmptyNotice
          icon={FileTextIcon}
          action={
            <Button type="button" variant="outline" onClick={() => setDialog({ kind: "add" })}>
              <PlusIcon aria-hidden />
              {t("add.button")}
            </Button>
          }
        >
          {t("empty")}
        </EmptyNotice>
      ) : (
        <>
          <p className="text-sm text-muted-foreground" data-testid="requirements-summary">
            {t("summary", { total: summary.total, mandatory: summary.mandatory, minors: summary.requiredForMinors })}
          </p>
          <ol aria-label={t("listLabel")} className="flex flex-col gap-3">
            {rows.map((row, index) => (
              <RequirementRow
                key={row.code}
                row={row}
                position={index + 1}
                count={rows.length}
                busy={busy}
                onPatch={(body) => run([{ code: row.code, body }])}
                onMove={(direction) => run(planMove(all, row.code, direction))}
                onRetire={() => setDialog({ kind: "retire", row })}
              />
            ))}
          </ol>
          {retired.length > 0 ? (
            <section aria-labelledby="retired-title" className="flex flex-col gap-3">
              <h2 id="retired-title" className="text-sm font-semibold text-muted-foreground">
                {t("retired.title")}
              </h2>
              <ul className="flex flex-col gap-3">
                {retired.map((row) => (
                  <RetiredRow key={row.code} row={row} busy={busy} onRestore={() => restore.mutate(row.code)} />
                ))}
              </ul>
            </section>
          ) : null}
        </>
      )}
      {dialog?.kind === "add" ? <AddRequirementDialog country={country} taken={all.map((r) => r.code)} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "retire" ? (
        <ConfirmDialog
          title={t("retire.title", { name: dialog.row.name })}
          description={t("retire.body")}
          confirmLabel={t("retire.confirm")}
          pending={retire.isPending}
          error={retire.isError ? errorMessage(retire.error, t("saveFailed")) : null}
          onConfirm={() => retire.mutate(dialog.row.code)}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </div>
  );
}

export function RequirementRow({
  row,
  position,
  count,
  busy,
  onPatch,
  onMove,
  onRetire,
}: {
  row: Requirement;
  position: number;
  count: number;
  busy: boolean;
  onPatch: (body: RequirementPatch["body"]) => void;
  onMove: (direction: Direction) => void;
  onRetire: () => void;
}) {
  const t = useTranslations("console.tutorRequirements");
  const index = position - 1;
  const mandatoryId = `requirement-${row.code}-mandatory`;
  const minorsId = `requirement-${row.code}-minors`;
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid={`requirement-${row.code}`}>
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div className="flex min-w-0 flex-col gap-3">
          <div className="flex flex-wrap items-center gap-2">
            <span aria-hidden className="grid size-7 shrink-0 place-items-center rounded-full bg-muted text-sm font-semibold text-muted-foreground">
              {position}
            </span>
            <h3 className="font-semibold">{row.name}</h3>
            <Badge variant="outline">{row.requiresDocument ? t("documentNeeded") : t("noDocument")}</Badge>
          </div>
          <div className="flex min-h-11 items-center gap-3">
            <Switch id={mandatoryId} checked={row.mandatory} disabled={busy} aria-label={t("mandatoryFor", { name: row.name })} onCheckedChange={(mandatory) => onPatch({ mandatory })} />
            <label htmlFor={mandatoryId} className="text-sm font-medium">
              {t("mandatory")}
            </label>
          </div>
          <div className="flex flex-col gap-1">
            <div className="flex min-h-11 items-center gap-3">
              <Switch
                id={minorsId}
                checked={row.requiredForMinors}
                disabled={busy || minorsSwitchDisabled(row)}
                aria-label={t("minorsFor", { name: row.name })}
                onCheckedChange={(requiredForMinors) => onPatch({ requiredForMinors })}
              />
              <label htmlFor={minorsId} className="flex items-center gap-2 text-sm font-medium">
                <BabyIcon className="size-4 text-muted-foreground" aria-hidden />
                {t("minors")}
              </label>
            </div>
            <p className="text-sm text-muted-foreground">{minorsSwitchDisabled(row) ? t("minorsNoDocument") : t("minorsHint")}</p>
          </div>
        </div>
        <div className="flex shrink-0 gap-1">
          <Button type="button" variant="outline" size="icon" disabled={busy || !canMove(count, index, "up")} aria-label={t("moveUp", { name: row.name })} onClick={() => onMove("up")}>
            <ArrowUpIcon aria-hidden />
          </Button>
          <Button type="button" variant="outline" size="icon" disabled={busy || !canMove(count, index, "down")} aria-label={t("moveDown", { name: row.name })} onClick={() => onMove("down")}>
            <ArrowDownIcon aria-hidden />
          </Button>
        </div>
      </div>
      <div className="flex flex-col gap-3 border-t pt-3 sm:flex-row sm:items-end sm:justify-between">
        {row.requiresDocument ? <ValidityField row={row} busy={busy} onSave={(patch) => onPatch(patch.body)} /> : <span />}
        <Button type="button" variant="outline" disabled={busy} aria-label={t("retire.for", { name: row.name })} onClick={onRetire} data-testid={`requirement-${row.code}-retire`}>
          <ArchiveIcon aria-hidden />
          {t("retire.button")}
        </Button>
      </div>
    </li>
  );
}

/** How long an accepted document counts, in months; empty means it never expires. Save shows only for a changed value. */
function ValidityField({ row, busy, onSave }: { row: Requirement; busy: boolean; onSave: (patch: RequirementPatch) => void }) {
  const t = useTranslations("console.tutorRequirements");
  const [text, setText] = useState(row.validityMonths === null ? "" : String(row.validityMonths));
  const patch = validityPatch(row, text);
  const invalid = patch === null && text.trim() !== (row.validityMonths === null ? "" : String(row.validityMonths));
  return (
    <div className="flex flex-col gap-1" data-testid={`requirement-${row.code}-validity`}>
      <FormField label={t("validity.label")} hint={t("validity.hint")} error={invalid ? t("validity.invalid") : null} className="sm:max-w-xs">
        {(props) => (
          <div className="flex items-center gap-2">
            <Input {...props} inputMode="numeric" autoComplete="off" value={text} placeholder={t("validity.never")} disabled={busy} onChange={(e) => setText(e.target.value)} className="w-32" />
            {patch ? (
              <Button type="button" disabled={busy} onClick={() => onSave(patch)}>
                <CalendarClockIcon aria-hidden />
                {t("validity.save")}
              </Button>
            ) : null}
          </div>
        )}
      </FormField>
    </div>
  );
}

/** A retired requirement: asked of nobody, kept for the record; it can be restored with the settings it had. */
function RetiredRow({ row, busy, onRestore }: { row: Requirement; busy: boolean; onRestore: () => void }) {
  const t = useTranslations("console.tutorRequirements");
  const formatInstant = useFormatInstant();
  return (
    <li className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-dashed bg-muted/40 p-4" data-testid={`requirement-${row.code}`}>
      <div className="flex min-w-0 flex-col gap-1">
        <div className="flex flex-wrap items-center gap-2">
          <h3 className="font-semibold text-muted-foreground">{row.name}</h3>
          <Badge variant="outline">{t("retired.badge")}</Badge>
        </div>
        {row.retiredAt ? <p className="text-sm text-muted-foreground">{t("retired.on", { date: formatInstant(row.retiredAt) })}</p> : null}
      </div>
      <Button type="button" variant="outline" disabled={busy} aria-label={t("restore.for", { name: row.name })} onClick={onRestore} data-testid={`requirement-${row.code}-restore`}>
        <RotateCcwIcon aria-hidden />
        {t("restore.button")}
      </Button>
    </li>
  );
}

/** The form that adds a requirement to the chosen country: a code, the name in each language (the default one required) and its rules. */
export function AddRequirementDialog({ country, taken, onClose }: { country: string; taken: readonly string[]; onClose: () => void }) {
  const t = useTranslations("console.tutorRequirements");
  const locale = useLocale();
  const [draft, setDraft] = useState<RequirementDraft>(emptyDraft);
  const [showErrors, setShowErrors] = useState(false);
  const problems = draftProblems(draft, taken);

  const create = useSubmit({
    mutationFn: (body: ReturnType<typeof toCreateBody>, key: string) => createRequirement(country, body, key),
    invalidate: [requirementKeys.all],
    successMessage: t("add.done"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });

  const set = (patch: Partial<RequirementDraft>) => setDraft((d) => ({ ...d, ...patch }));
  const setName = (language: string, text: string) =>
    setDraft((d) => {
      const names = { ...d.names, [language]: text };
      // The code follows the default-language name until the person types in the code field.
      return { ...d, names, ...(language === DEFAULT_LOCALE && !d.codeEdited ? { code: suggestCode(text) } : {}) };
    });

  return (
    <FormDialog
      icon={PlusIcon}
      title={t("add.title")}
      description={t("add.description")}
      submitLabel={t("add.submit")}
      pending={create.isPending}
      error={create.isError ? errorMessage(create.error, t("saveFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShowErrors(true);
        if (Object.keys(problems).length > 0) return;
        create.mutate(toCreateBody(draft));
      }}
    >
      {LOCALE_CODES.map((language) => (
        <FormField
          key={language}
          label={t("add.nameIn", { language: languageLabel(language, locale) })}
          error={showErrors && language === DEFAULT_LOCALE && problems.name ? t(`add.problem.${problems.name}`) : null}
        >
          {(props) => <Input {...props} value={draft.names[language] ?? ""} autoComplete="off" onChange={(e) => setName(language, e.target.value)} />}
        </FormField>
      ))}
      <FormField label={t("add.code")} hint={t("add.codeHint")} error={showErrors && problems.code ? t(`add.problem.${problems.code}`) : null}>
        {(props) => (
          <Input {...props} value={draft.code} autoComplete="off" spellCheck={false} onChange={(e) => set({ code: e.target.value.toUpperCase(), codeEdited: true })} />
        )}
      </FormField>
      <SwitchRow label={t("add.documentNeeded")} checked={draft.requiresDocument} onChange={(requiresDocument) => set({ requiresDocument })} />
      <SwitchRow label={t("mandatory")} checked={draft.mandatory} onChange={(mandatory) => set({ mandatory })} />
      <SwitchRow label={t("minors")} checked={draft.requiredForMinors} error={showErrors && problems.minors ? t(`add.problem.${problems.minors}`) : null} onChange={(requiredForMinors) => set({ requiredForMinors })} />
      <FormField label={t("validity.label")} hint={t("validity.hint")} error={showErrors && problems.validity ? t(`add.problem.${problems.validity}`) : null}>
        {(props) => <Input {...props} inputMode="numeric" autoComplete="off" value={draft.validity} placeholder={t("validity.never")} onChange={(e) => set({ validity: e.target.value })} className="w-32" />}
      </FormField>
    </FormDialog>
  );
}

function SwitchRow({ label, checked, error, onChange }: { label: string; checked: boolean; error?: string | null; onChange: (value: boolean) => void }) {
  return (
    <div className="flex flex-col gap-1">
      <div className="flex min-h-11 items-center gap-3">
        <Switch checked={checked} aria-label={label} onCheckedChange={onChange} />
        <span className="text-sm font-medium">{label}</span>
      </div>
      {error ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
    </div>
  );
}
