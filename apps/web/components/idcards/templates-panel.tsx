"use client";

import { useQueryClient } from "@tanstack/react-query";
import { PencilIcon, PlusIcon, SwatchBookIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { useSchool } from "@/components/school/school-context";
import { errorMessage } from "@/lib/console/errors";
import type { IdCardTemplate } from "@/lib/idcards/cards";
import { createTemplate, ik, updateTemplate } from "@/lib/idcards/queries";
import {
  ACCENTS,
  EMPTY_TEMPLATE,
  NAME_MAX,
  VALIDITY,
  fieldsFor,
  formFromTemplate,
  parseTemplateForm,
  patchFromForm,
  readLayout,
  type CardField,
  type TemplateErrors,
  type TemplateForm,
} from "@/lib/idcards/template";
import { useTemplates } from "./use-idcards";

/** The school's card templates: the choices of the closed layout vocabulary (fields, accent, logo, photo, QR, validity). */
export function TemplatesPanel() {
  const t = useTranslations("school.idcards.templates");
  const templates = useTemplates();
  const [editing, setEditing] = useState<IdCardTemplate | "new" | null>(null);

  return (
    <section className="flex flex-col gap-4" aria-labelledby="idcards-templates-title" data-testid="idcards-templates">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 id="idcards-templates-title" className="text-lg font-bold">
            {t("title")}
          </h2>
          <p className="text-muted-foreground">{t("intro")}</p>
        </div>
        <Button onClick={() => setEditing("new")} data-testid="idcards-template-new">
          <PlusIcon aria-hidden />
          {t("new")}
        </Button>
      </div>
      {templates.isPending ? (
        <LoadingRows rows={2} />
      ) : templates.isError ? (
        <ErrorNotice message={errorMessage(templates.error, t("loadFailed"))} onRetry={() => void templates.refetch()} />
      ) : templates.data.length === 0 ? (
        <EmptyNotice
          icon={SwatchBookIcon}
          action={
            <Button onClick={() => setEditing("new")}>
              <PlusIcon aria-hidden />
              {t("new")}
            </Button>
          }
        >
          {t("empty")}
        </EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-2">
          {templates.data.map((tpl) => (
            <TemplateRow key={tpl.id} template={tpl} onEdit={() => setEditing(tpl)} />
          ))}
        </ul>
      )}
      {editing ? <TemplateDialog template={editing === "new" ? null : editing} onClose={() => setEditing(null)} /> : null}
    </section>
  );
}

function TemplateRow({ template, onEdit }: { template: IdCardTemplate; onEdit: () => void }) {
  const t = useTranslations("school.idcards.templates");
  const tField = useTranslations("school.idcards.field");
  const tAccent = useTranslations("school.idcards.accent");
  const layout = readLayout(template.layout, template.subjectType);
  return (
    <li className="flex flex-wrap items-center gap-x-3 gap-y-2 rounded-2xl border bg-card p-3" data-testid={`idcards-template-${template.id}`}>
      <div className="min-w-0 flex-1">
        <p className="flex flex-wrap items-center gap-2 font-semibold break-words">
          {template.name}
          <Badge variant="secondary">{t(`kind.${template.subjectType}`)}</Badge>
          <Badge variant={template.active ? "default" : "outline"}>{template.active ? t("active") : t("inactive")}</Badge>
        </p>
        <p className="text-sm text-muted-foreground">
          {t("summary", { months: template.validityMonths, accent: tAccent(layout.accent) })}
          {" · "}
          {layout.fields.map((f) => tField(f)).join(", ")}
          {template.showsPhoto ? ` · ${t("withPhoto")}` : ""}
          {template.showsQr ? ` · ${t("withQr")}` : ""}
        </p>
      </div>
      <Button variant="outline" size="sm" className="min-h-11" onClick={onEdit} aria-label={t("editFor", { name: template.name })}>
        <PencilIcon aria-hidden />
        {t("edit")}
      </Button>
    </li>
  );
}

function TemplateDialog({ template, onClose }: { template: IdCardTemplate | null; onClose: () => void }) {
  const t = useTranslations("school.idcards.templates");
  const tField = useTranslations("school.idcards.field");
  const tAccent = useTranslations("school.idcards.accent");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const [form, setForm] = useState<TemplateForm>(template ? formFromTemplate(template) : EMPTY_TEMPLATE);
  const [errors, setErrors] = useState<TemplateErrors>({});
  const [active, setActive] = useState(template?.active ?? true);

  const save = useSubmit({
    mutationFn: async (_: void, key) => {
      const parsed = parseTemplateForm(form);
      if (!parsed.ok) throw new Error("invalid");
      return template ? updateTemplate(school.id, template.id, { ...patchFromForm(parsed.body), active }) : createTemplate(school.id, parsed.body, key);
    },
    successMessage: template ? t("saved") : t("created"),
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ik.templates(school.id) });
      void queryClient.invalidateQueries({ queryKey: ik.availability(school.id) });
      onClose();
    },
  });

  const kindFields = fieldsFor(form.subjectType);
  const toggle = (field: CardField, on: boolean) => setForm((f) => ({ ...f, fields: on ? [...f.fields, field] : f.fields.filter((x) => x !== field) }));
  const setKind = (value: string) => {
    const subjectType = value === "STAFF" ? "STAFF" : "STUDENT";
    const allowed = new Set<CardField>(fieldsFor(subjectType));
    setForm((f) => ({ ...f, subjectType, fields: f.fields.filter((x) => allowed.has(x)) }));
  };

  return (
    <FormDialog
      title={template ? t("editTitle") : t("newTitle")}
      description={t("dialogIntro")}
      icon={SwatchBookIcon}
      submitLabel={template ? t("save") : t("create")}
      pending={save.isPending}
      error={save.isError && save.error.message !== "invalid" ? errorMessage(save.error, t("failed")) : null}
      onSubmit={() => {
        const parsed = parseTemplateForm(form);
        setErrors(parsed.ok ? {} : parsed.errors);
        if (parsed.ok) save.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("name")} error={errors.name ? t(`errors.name.${errors.name}`, { max: NAME_MAX }) : null}>
        {(props) => <Input {...props} maxLength={NAME_MAX + 20} autoComplete="off" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />}
      </FormField>
      {template === null ? (
        <SelectField label={t("kindLabel")} value={form.subjectType} onChange={setKind} options={(["STUDENT", "STAFF"] as const).map((k) => ({ value: k, label: t(`kind.${k}`) }))} />
      ) : null}
      <FormField label={t("validity")} hint={t("validityHint", { min: VALIDITY.min, max: VALIDITY.max, default: VALIDITY.default })} error={errors.validityMonths ? t("errors.validity", { min: VALIDITY.min, max: VALIDITY.max }) : null}>
        {(props) => <Input {...props} inputMode="numeric" autoComplete="off" placeholder={String(VALIDITY.default)} value={form.validityMonths} onChange={(e) => setForm({ ...form, validityMonths: e.target.value })} />}
      </FormField>
      <fieldset className="flex flex-col gap-1">
        <legend className="text-sm font-medium">{t("fields")}</legend>
        {kindFields.map((field) => (
          <CheckboxField key={field} label={tField(field)} checked={form.fields.includes(field)} onChange={(on) => toggle(field, on)} />
        ))}
        {errors.fields ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {t("errors.fields")}
          </p>
        ) : null}
      </fieldset>
      <SelectField label={t("accent")} hint={t("accentHint")} value={form.accent} onChange={(v) => setForm({ ...form, accent: v as TemplateForm["accent"] })} options={ACCENTS.map((a) => ({ value: a, label: tAccent(a) }))} />
      <CheckboxField label={t("showLogo")} checked={form.showLogo} onChange={(v) => setForm({ ...form, showLogo: v })} />
      <CheckboxField label={t("showsPhoto")} checked={form.showsPhoto} onChange={(v) => setForm({ ...form, showsPhoto: v })} />
      <CheckboxField label={t("showsQr")} hint={t("showsQrHint")} checked={form.showsQr} onChange={(v) => setForm({ ...form, showsQr: v })} />
      {template ? <CheckboxField label={t("activeLabel")} hint={t("activeHint")} checked={active} onChange={setActive} /> : null}
    </FormDialog>
  );
}
