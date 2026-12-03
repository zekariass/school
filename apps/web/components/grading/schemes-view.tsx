"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CopyIcon, PencilIcon, PlusIcon, ScaleIcon, StarIcon, Trash2Icon } from "lucide-react";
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
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { copyTemplate, createScheme, deleteScheme, gk, setDefaultScheme, updateScheme } from "@/lib/grading/queries";
import {
  ROUNDING_MODES,
  ROUNDING_PLACES,
  type RoundingMode,
  emptyBand,
  initialScheme,
  MAX_BANDS,
  MAX_NAME,
  moveItem,
  schemeBody,
  schemeFormFrom,
  schemeProblems,
  SCHEME_TYPES,
  splitSchemes,
  type SchemeFormState,
  type SchemeProblem,
} from "@/lib/grading/scheme";
import type { Scheme, SchemeType } from "@/lib/grading/types";
import { useSchemes } from "./use-grading";

type Dialog = { kind: "new" } | { kind: "edit"; scheme: Scheme } | { kind: "copy"; template: Scheme } | { kind: "delete"; scheme: Scheme } | null;

/**
 * The school's grading schemes (scales and bands) and the country's templates. A template is read only: it is copied into a
 * scheme of the school, which is then edited. One scheme is the school's default (the one an assessment uses when it names none).
 * The API refuses what is wrong (overlapping bands, a scheme in use) with its own sentence, shown in the dialog that was open.
 */
export function SchemesView() {
  const t = useTranslations("school.grading.schemes");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const schemes = useSchemes(school.id);
  const [dialog, setDialog] = useState<Dialog>(null);
  const [error, setError] = useState<string | null>(null);

  const refresh = () => queryClient.invalidateQueries({ queryKey: gk.schemes(school.id) });
  const makeDefault = useMutation({
    gcTime: 0,
    mutationFn: (id: string) => setDefaultScheme(school.id, id),
    onSuccess: async () => {
      toast.success(t("defaultSet"));
      await refresh();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });
  const remove = useMutation({
    gcTime: 0,
    mutationFn: (id: string) => deleteScheme(school.id, id),
    onSuccess: async () => {
      toast.success(t("deleted"));
      setDialog(null);
      await refresh();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  if (schemes.isPending) return <LoadingRows rows={3} />;
  if (schemes.isError) return <ErrorNotice message={errorMessage(schemes.error, t("loadFailed"))} onRetry={() => void schemes.refetch()} />;
  const { own, templates } = splitSchemes(schemes.data);

  return (
    <div className="flex flex-col gap-6" data-testid="schemes-view">
      <section aria-labelledby="schemes-own" className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 id="schemes-own" className="text-lg font-bold">
            {t("own.title")}
          </h2>
          <Button type="button" onClick={() => { setError(null); setDialog({ kind: "new" }); }} data-testid="scheme-new">
            <PlusIcon aria-hidden />
            {t("new")}
          </Button>
        </div>
        {error && !dialog ? <ErrorNotice message={error} /> : null}
        {own.length === 0 ? (
          <EmptyNotice icon={ScaleIcon}>{t("own.empty")}</EmptyNotice>
        ) : (
          <ul className="grid gap-3 md:grid-cols-2">
            {own.map((scheme) => (
              <SchemeCard
                key={scheme.id}
                scheme={scheme}
                actions={
                  <>
                    <Button type="button" variant="outline" size="sm" onClick={() => { setError(null); setDialog({ kind: "edit", scheme }); }}>
                      <PencilIcon aria-hidden />
                      {t("edit")}
                    </Button>
                    {!scheme.defaultScheme ? (
                      <Button type="button" variant="outline" size="sm" disabled={makeDefault.isPending} onClick={() => { setError(null); makeDefault.mutate(scheme.id); }}>
                        <StarIcon aria-hidden />
                        {t("makeDefault")}
                      </Button>
                    ) : null}
                    <Button type="button" variant="ghost" size="sm" onClick={() => { setError(null); setDialog({ kind: "delete", scheme }); }}>
                      <Trash2Icon aria-hidden />
                      {t("delete")}
                    </Button>
                  </>
                }
              />
            ))}
          </ul>
        )}
      </section>

      <section aria-labelledby="schemes-templates" className="flex flex-col gap-3">
        <div>
          <h2 id="schemes-templates" className="text-lg font-bold">
            {t("templates.title")}
          </h2>
          <p className="text-sm text-muted-foreground">{t("templates.help")}</p>
        </div>
        {templates.length === 0 ? (
          <EmptyNotice icon={ScaleIcon}>{t("templates.empty")}</EmptyNotice>
        ) : (
          <ul className="grid gap-3 md:grid-cols-2">
            {templates.map((template) => (
              <SchemeCard
                key={template.id}
                scheme={template}
                actions={
                  <Button type="button" variant="outline" size="sm" onClick={() => { setError(null); setDialog({ kind: "copy", template }); }} data-testid="scheme-copy">
                    <CopyIcon aria-hidden />
                    {t("copy")}
                  </Button>
                }
              />
            ))}
          </ul>
        )}
      </section>

      {dialog?.kind === "new" ? <SchemeFormDialog schoolId={school.id} mode={{ kind: "create" }} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "edit" ? <SchemeFormDialog schoolId={school.id} mode={{ kind: "edit", scheme: dialog.scheme }} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "copy" ? <CopyDialog schoolId={school.id} template={dialog.template} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "delete" ? (
        <ConfirmDialog
          title={t("confirmDelete.title")}
          description={t("confirmDelete.body")}
          confirmLabel={t("confirmDelete.confirm")}
          pending={remove.isPending}
          error={error}
          onConfirm={() => { setError(null); remove.mutate(dialog.scheme.id); }}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </div>
  );
}

function SchemeCard({ scheme, actions }: { scheme: Scheme; actions: React.ReactNode }) {
  const t = useTranslations("school.grading.schemes");
  const tt = useTranslations("school.grading.schemes.types");
  return (
    <li>
      <Card className="h-full shadow-sm" data-testid="scheme-card">
        <CardContent className="flex h-full flex-col gap-3 p-4">
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="text-base font-bold">{scheme.name}</h3>
            <Badge variant="outline">{tt(scheme.schemeType)}</Badge>
            {scheme.defaultScheme ? <Badge>{t("default")}</Badge> : null}
          </div>
          <p className="text-sm text-muted-foreground">{t("scale", { max: scheme.maxValue })}</p>
          <ul className="flex flex-wrap gap-1.5" aria-label={t("bands")}>
            {scheme.bands.map((band) => (
              <li key={band.id} className="rounded-lg border px-2 py-1 text-sm">
                <span className="font-semibold">{band.label}</span>
                <span className="ms-1.5 text-muted-foreground tabular-nums">{t("bandRange", { min: band.minValue, max: band.maxValue })}</span>
              </li>
            ))}
          </ul>
          <div className="mt-auto flex flex-wrap gap-2 pt-1">{actions}</div>
        </CardContent>
      </Card>
    </li>
  );
}

function CopyDialog({ schoolId, template, onClose }: { schoolId: string; template: Scheme; onClose: () => void }) {
  const t = useTranslations("school.grading.schemes.copyDialog");
  const queryClient = useQueryClient();
  const [name, setName] = useState(template.name);
  const [error, setError] = useState<string | null>(null);
  const key = useRef(newIdempotencyKey());
  const save = useMutation({
    gcTime: 0,
    mutationFn: () => copyTemplate(schoolId, template.id, name.trim() === template.name ? undefined : name.trim() || undefined, key.current),
    onSuccess: async () => {
      toast.success(t("done"));
      await queryClient.invalidateQueries({ queryKey: gk.schemes(schoolId) });
      onClose();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });
  return (
    <FormDialog title={t("title")} description={t("help", { name: template.name })} icon={CopyIcon} submitLabel={t("submit")} pending={save.isPending} error={error} onSubmit={() => { setError(null); save.mutate(); }} onClose={onClose}>
      <FormField label={t("name")}>
        {(props) => <Input {...props} value={name} maxLength={MAX_NAME} onChange={(e) => setName(e.target.value)} data-testid="scheme-copy-name" />}
      </FormField>
    </FormDialog>
  );
}

function SchemeFormDialog({ schoolId, mode, onClose }: { schoolId: string; mode: { kind: "create" } | { kind: "edit"; scheme: Scheme }; onClose: () => void }) {
  const t = useTranslations("school.grading.schemes.form");
  const tp = useTranslations("school.grading.schemes.form.problems");
  const tt = useTranslations("school.grading.schemes.types");
  const queryClient = useQueryClient();
  const editing = mode.kind === "edit";
  const [state, setState] = useState<SchemeFormState>(() => (mode.kind === "edit" ? schemeFormFrom(mode.scheme) : initialScheme()));
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef(newIdempotencyKey());
  const problems = schemeProblems(state);
  const set = (patch: Partial<SchemeFormState>) => setState((prev) => ({ ...prev, ...patch }));
  const setBand = (index: number, patch: Partial<SchemeFormState["bands"][number]>) => set({ bands: state.bands.map((b, i) => (i === index ? { ...b, ...patch } : b)) });
  const has = (...which: SchemeProblem[]) => (showProblems ? problems.find((p) => which.includes(p)) : undefined);
  const msg = (...which: SchemeProblem[]) => {
    const found = has(...which);
    return found ? tp(found, { max: MAX_NAME, bands: MAX_BANDS }) : null;
  };

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => (mode.kind === "edit" ? updateScheme(schoolId, mode.scheme.id, schemeBody(state)) : createScheme(schoolId, schemeBody(state), key.current)),
    onSuccess: async () => {
      toast.success(t(editing ? "saved" : "created"));
      await queryClient.invalidateQueries({ queryKey: gk.schemes(schoolId) });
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
      <div className="flex flex-col gap-4" data-testid="scheme-form">
        <FormField label={t("name")} error={msg("nameRequired", "nameTooLong")}>
          {(props) => <Input {...props} value={state.name} maxLength={MAX_NAME} onChange={(e) => set({ name: e.target.value })} data-testid="scheme-name" />}
        </FormField>
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField label={t("type")} value={state.schemeType} onChange={(v) => set({ schemeType: v as SchemeType })} options={SCHEME_TYPES.map((value) => ({ value, label: tt(value) }))} />
          <FormField label={t("scale")} hint={t("scaleHint")} error={msg("maxInvalid")}>
            {(props) => <Input {...props} inputMode="decimal" value={state.maxValue} onChange={(e) => set({ maxValue: e.target.value })} data-testid="scheme-scale" />}
          </FormField>
        </div>

        <fieldset className="flex flex-col gap-2">
          <legend className="text-sm font-medium">{t("bands")}</legend>
          <p className="text-sm text-muted-foreground">{t("bandsHint")}</p>
          <ul className="flex flex-col gap-2">
            {state.bands.map((band, index) => (
              <li key={index} className="grid grid-cols-2 items-end gap-2 rounded-2xl border p-3 sm:grid-cols-[1.5fr_1fr_1fr_1fr_auto]" data-testid="band-row">
                <FormField label={t("band.label")}>
                  {(props) => <Input {...props} value={band.label} onChange={(e) => setBand(index, { label: e.target.value })} />}
                </FormField>
                <FormField label={t("band.min")}>
                  {(props) => <Input {...props} inputMode="decimal" value={band.minValue} onChange={(e) => setBand(index, { minValue: e.target.value })} />}
                </FormField>
                <FormField label={t("band.max")}>
                  {(props) => <Input {...props} inputMode="decimal" value={band.maxValue} onChange={(e) => setBand(index, { maxValue: e.target.value })} />}
                </FormField>
                <FormField label={t("band.points")}>
                  {(props) => <Input {...props} inputMode="decimal" value={band.gpaValue} onChange={(e) => setBand(index, { gpaValue: e.target.value })} />}
                </FormField>
                <span className="col-span-2 flex gap-1 sm:col-span-1">
                  <Button type="button" variant="ghost" size="icon" aria-label={t("band.up", { number: index + 1 })} disabled={index === 0} onClick={() => set({ bands: moveItem(state.bands, index, index - 1) })}>
                    <span aria-hidden>↑</span>
                  </Button>
                  <Button type="button" variant="ghost" size="icon" aria-label={t("band.down", { number: index + 1 })} disabled={index === state.bands.length - 1} onClick={() => set({ bands: moveItem(state.bands, index, index + 1) })}>
                    <span aria-hidden>↓</span>
                  </Button>
                  <Button type="button" variant="ghost" size="icon" aria-label={t("band.remove", { number: index + 1 })} onClick={() => set({ bands: state.bands.filter((_, i) => i !== index) })}>
                    <Trash2Icon aria-hidden />
                  </Button>
                </span>
              </li>
            ))}
          </ul>
          <Button type="button" variant="outline" className="self-start" onClick={() => set({ bands: [...state.bands, emptyBand()] })} disabled={state.bands.length >= MAX_BANDS}>
            <PlusIcon aria-hidden />
            {t("band.add")}
          </Button>
          {msg("tooManyBands", "bandLabel", "bandRange", "bandGpa") ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {msg("tooManyBands", "bandLabel", "bandRange", "bandGpa")}
            </p>
          ) : null}
        </fieldset>

        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label={t("roundingPlaces")}
            value={state.roundingPlaces}
            onChange={(roundingPlaces) => set({ roundingPlaces })}
            options={ROUNDING_PLACES.map((value) => ({ value, label: value }))}
            hint={t("roundingHint")}
          />
          <SelectField
            label={t("roundingMode")}
            value={state.roundingMode}
            onChange={(v) => set({ roundingMode: v as RoundingMode })}
            options={ROUNDING_MODES.map((value) => ({ value, label: t(`roundingModes.${value}`) }))}
          />
        </div>

        <label className="flex min-h-11 cursor-pointer items-center gap-3 text-sm font-medium">
          <input type="checkbox" className="size-5 accent-primary" checked={state.makeDefault} onChange={(e) => set({ makeDefault: e.target.checked })} />
          {t("makeDefault")}
        </label>
      </div>
    </FormDialog>
  );
}
