"use client";

import { ArchiveIcon, CheckCircle2Icon, LayersIcon, PencilIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage, fieldErrors } from "@/lib/console/errors";
import { canManageFees } from "@/lib/fees/access";
import { buildStructure, MAX_NAME, type StructureForm, type StructureItemForm, type FormError } from "@/lib/fees/forms";
import { BILLING_CYCLES, fetchStructures, fk, type BillingCycle, type FeeStructure } from "@/lib/fees/queries";
import { structureActions, type StructureAction } from "@/lib/fees/view";
import { ListBody, Money, ToneBadge, useFeeList, useProblemMessage } from "./fees-ui";
import { useCampuses, useGradeLevels, useItemOptions, useYears } from "./lookups";

/** Fee structures: what one grade pays in one academic year, item by item, each with its billing cycle. */
export function StructuresView() {
  const t = useTranslations("school.fees.structures");
  const { school, permissions } = useSchool();
  const manage = canManageFees(permissions);
  const years = useYears();
  const grades = useGradeLevels();
  const [editing, setEditing] = useState<FeeStructure | "new" | null>(null);
  const [confirm, setConfirm] = useState<{ structure: FeeStructure; action: "activate" | "archive" } | null>(null);
  const list = useFeeList(fk.structures(school.id), (cursor) => fetchStructures(school.id, {}, cursor));
  const yearName = (id: string) => years.data?.find((y) => y.id === id)?.name;
  const gradeName = (id?: string) => (id ? grades.data?.find((g) => g.id === id)?.name : undefined);
  const add = manage ? (
    <Button onClick={() => setEditing("new")}>
      <PlusIcon className="size-4" aria-hidden />
      {t("add")}
    </Button>
  ) : null;

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-muted-foreground">{t("intro")}</p>
        {add}
      </div>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={LayersIcon} emptyAction={add}>
        {(rows: FeeStructure[]) => (
          <ul className="flex flex-col gap-3">
            {rows.map((structure) => (
              <li key={structure.id}>
                <Card className="shadow-none">
                  <CardContent className="flex flex-col gap-3">
                    <div className="flex flex-wrap items-start justify-between gap-3">
                      <div className="min-w-0">
                        <h2 className="text-lg font-bold">{structure.name}</h2>
                        <p className="text-sm text-muted-foreground">
                          {[yearName(structure.academicYearId), gradeName(structure.gradeLevelId) ?? t("allGrades")].filter(Boolean).join(" · ")}
                        </p>
                      </div>
                      <div className="flex flex-wrap items-center gap-2">
                        <ToneBadge tone={structure.status === "ACTIVE" ? "good" : "neutral"}>{t(`status.${structure.status}`)}</ToneBadge>
                        {manage
                          ? structureActions(structure.status).map((action) => (
                              <StructureButton key={action} action={action} name={structure.name} onEdit={() => setEditing(structure)} onConfirm={(a) => setConfirm({ structure, action: a })} />
                            ))
                          : null}
                      </div>
                    </div>
                    {structure.items.length === 0 ? (
                      <p className="text-sm text-muted-foreground">{t("noItems")}</p>
                    ) : (
                      <ul className="flex flex-col divide-y rounded-xl border">
                        {structure.items.map((item) => (
                          <li key={item.id} className="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-sm">
                            <span className="min-w-0">
                              <span className="font-semibold">{item.name}</span>
                              <span className="text-muted-foreground"> · {t(`cycles.${item.billingCycle}`)}</span>
                              {item.optional ? <Badge variant="outline" className="ms-2">{t("optional")}</Badge> : null}
                            </span>
                            <Money minor={item.amountMinor} currency={structure.currencyCode} className="font-semibold" />
                          </li>
                        ))}
                      </ul>
                    )}
                  </CardContent>
                </Card>
              </li>
            ))}
          </ul>
        )}
      </ListBody>
      {editing !== null ? <StructureDialog structure={editing === "new" ? null : editing} onClose={() => setEditing(null)} /> : null}
      {confirm ? <StateDialog structure={confirm.structure} action={confirm.action} onClose={() => setConfirm(null)} /> : null}
    </div>
  );
}

function StructureButton({ action, name, onEdit, onConfirm }: { action: StructureAction; name: string; onEdit: () => void; onConfirm: (action: "activate" | "archive") => void }) {
  const t = useTranslations("school.fees.structures");
  if (action === "edit") {
    return (
      <Button size="sm" variant="outline" aria-label={t("edit", { name })} onClick={onEdit}>
        <PencilIcon className="size-4" aria-hidden />
        {t("editButton")}
      </Button>
    );
  }
  return (
    <Button size="sm" variant={action === "activate" ? "default" : "outline"} aria-label={t(`${action}Named`, { name })} onClick={() => onConfirm(action)}>
      {action === "activate" ? <CheckCircle2Icon className="size-4" aria-hidden /> : <ArchiveIcon className="size-4" aria-hidden />}
      {t(action)}
    </Button>
  );
}

function StateDialog({ structure, action, onClose }: { structure: FeeStructure; action: "activate" | "archive"; onClose: () => void }) {
  const t = useTranslations("school.fees.structures");
  const { school } = useSchool();
  const run = useSubmit({
    mutationFn: async () =>
      unwrap(
        action === "activate"
          ? await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/structures/{structureId}/activate", {
              params: { path: { schoolId: school.id, structureId: structure.id } },
            })
          : await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/structures/{structureId}/archive", {
              params: { path: { schoolId: school.id, structureId: structure.id } },
            }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t(`${action}Done`),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  return (
    <ConfirmDialog
      title={t(`${action}Title`, { name: structure.name })}
      description={t(`${action}Body`)}
      confirmLabel={t(action)}
      destructive={action === "archive"}
      pending={run.isPending}
      error={run.isError ? errorMessage(run.error, t("saveFailed")) : null}
      onConfirm={() => run.mutate()}
      onClose={onClose}
    />
  );
}

function StructureDialog({ structure, onClose }: { structure: FeeStructure | null; onClose: () => void }) {
  const t = useTranslations("school.fees.structures");
  const tv = useTranslations("school.fees.validation");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const years = useYears();
  const grades = useGradeLevels();
  const campuses = useCampuses();
  const itemOptions = useItemOptions();
  const [form, setForm] = useState<StructureForm>({
    name: structure?.name ?? "",
    academicYearId: structure?.academicYearId ?? "",
    gradeLevelId: structure?.gradeLevelId ?? "",
    campusId: structure?.campusId ?? "",
    items: (structure?.items ?? []).map((item) => ({ feeItemId: item.feeItemId, billingCycle: item.billingCycle, optional: item.optional })),
  });
  const [errors, setErrors] = useState<Record<string, FormError>>({});
  // The items the structure already has stay choosable even when they were retired since.
  const choices = new Map<string, string>([...(structure?.items ?? []).map((i) => [i.feeItemId, i.name] as const), ...(itemOptions.data?.items ?? []).map((i) => [i.id, i.name] as const)]);

  const save = useSubmit({
    mutationFn: async (_: void, idempotencyKey) => {
      const built = buildStructure(form);
      if (!built.ok) throw new Error("invalid");
      const api = getBrowserApi();
      if (structure) {
        return unwrap(
          await api.PATCH("/api/v1/schools/{schoolId}/fees/structures/{structureId}", {
            params: { path: { schoolId: school.id, structureId: structure.id } },
            body: { name: built.body.name, items: built.body.items },
          }),
        );
      }
      return unwrap(
        await api.POST("/api/v1/schools/{schoolId}/fees/structures", {
          params: { path: { schoolId: school.id } },
          headers: { "Idempotency-Key": idempotencyKey },
          body: built.body,
        }),
      );
    },
    invalidate: [fk.all(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const server = fieldErrors(save.error);
  const message = (field: string) => (errors[field] ? tv(errors[field]) : (server[field] ?? null));

  function setItem(index: number, patch: Partial<StructureItemForm>) {
    setForm({ ...form, items: form.items.map((item, i) => (i === index ? { ...item, ...patch } : item)) });
  }

  function submit() {
    const built = buildStructure(form);
    if (!built.ok) {
      setErrors(built.errors);
      return;
    }
    setErrors({});
    save.mutate();
  }

  return (
    <FormDialog
      icon={LayersIcon}
      title={structure ? t("editTitle") : t("add")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? problem(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
      className="sm:max-w-2xl"
    >
      <FormField label={t("fields.name")} error={message("name")}>
        {(props) => <Input {...props} value={form.name} maxLength={MAX_NAME} onChange={(e) => setForm({ ...form, name: e.target.value })} />}
      </FormField>
      {structure ? null : (
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label={t("fields.year")}
            value={form.academicYearId}
            onChange={(value) => setForm({ ...form, academicYearId: value })}
            placeholder={t("fields.pick")}
            error={message("academicYearId")}
            options={(years.data ?? []).map((y) => ({ value: y.id, label: y.name }))}
          />
          <SelectField
            label={t("fields.grade")}
            hint={t("fields.gradeHint")}
            value={form.gradeLevelId}
            onChange={(value) => setForm({ ...form, gradeLevelId: value })}
            noneLabel={t("allGrades")}
            options={(grades.data ?? []).map((g) => ({ value: g.id, label: g.name }))}
          />
          {(campuses.data?.items ?? []).length > 0 ? (
            <SelectField
              label={t("fields.campus")}
              value={form.campusId}
              onChange={(value) => setForm({ ...form, campusId: value })}
              noneLabel={t("allCampuses")}
              options={(campuses.data?.items ?? []).map((c) => ({ value: c.id, label: c.name }))}
            />
          ) : null}
        </div>
      )}
      <fieldset className="flex flex-col gap-3">
        <legend className="mb-1 text-sm font-medium">{t("fields.items")}</legend>
        {form.items.map((item, index) => (
          <div key={index} className="flex flex-col gap-2 rounded-2xl border p-3">
            <div className="grid gap-3 sm:grid-cols-2">
              <SelectField
                label={t("fields.item", { number: index + 1 })}
                value={item.feeItemId}
                onChange={(value) => setItem(index, { feeItemId: value })}
                placeholder={t("fields.pick")}
                error={message(`items.${index}`)}
                options={[...choices].map(([value, label]) => ({ value, label }))}
              />
              <SelectField
                label={t("fields.cycle", { number: index + 1 })}
                value={item.billingCycle}
                onChange={(value) => setItem(index, { billingCycle: value as BillingCycle })}
                options={BILLING_CYCLES.map((c) => ({ value: c, label: t(`cycles.${c}`) }))}
              />
            </div>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <CheckboxField label={t("fields.optional")} checked={item.optional} onChange={(checked) => setItem(index, { optional: checked })} />
              <Button type="button" variant="ghost" size="sm" aria-label={t("removeItem", { number: index + 1 })} onClick={() => setForm({ ...form, items: form.items.filter((_, i) => i !== index) })}>
                <Trash2Icon className="size-4" aria-hidden />
                {t("remove")}
              </Button>
            </div>
          </div>
        ))}
        {message("items") ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {message("items")}
          </p>
        ) : null}
        <div>
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => setForm({ ...form, items: [...form.items, { feeItemId: "", billingCycle: "MONTHLY", optional: false }] })}
          >
            <PlusIcon className="size-4" aria-hidden />
            {t("addItem")}
          </Button>
        </div>
        {itemOptions.isSuccess && itemOptions.data.items.length === 0 ? <p className="text-sm text-muted-foreground">{t("noItemsYet")}</p> : null}
      </fieldset>
    </FormDialog>
  );
}
