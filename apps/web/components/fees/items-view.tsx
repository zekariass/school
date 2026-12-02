"use client";

import { PencilIcon, PlusIcon, TagIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { fieldErrors } from "@/lib/console/errors";
import { canManageFees } from "@/lib/fees/access";
import { buildItem, MAX_NAME, type ItemForm, type FormError } from "@/lib/fees/forms";
import { minorToInput } from "@/lib/fees/money";
import { FEE_CATEGORIES, fetchItems, fk, type FeeCategory, type FeeItem } from "@/lib/fees/queries";
import { ListBody, Money, useFeeList, useProblemMessage } from "./fees-ui";
import { useYears } from "./lookups";

/** The price list: what the school charges for. Changing a price never changes an invoice that was already issued. */
export function ItemsView() {
  const t = useTranslations("school.fees.items");
  const { school, permissions } = useSchool();
  const manage = canManageFees(permissions);
  const [showRetired, setShowRetired] = useState(false);
  const [editing, setEditing] = useState<FeeItem | "new" | null>(null);
  const filters = showRetired ? {} : { active: true };
  const list = useFeeList(fk.items(school.id, filters), (cursor) => fetchItems(school.id, filters, cursor));
  const retire = useSubmit({
    mutationFn: async (item: FeeItem) =>
      unwrap(
        await getBrowserApi().PATCH("/api/v1/schools/{schoolId}/fees/items/{itemId}", {
          params: { path: { schoolId: school.id, itemId: item.id } },
          body: { active: !item.active },
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
  });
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
      <CheckboxField label={t("showRetired")} checked={showRetired} onChange={setShowRetired} />
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={TagIcon} emptyAction={add}>
        {(rows: FeeItem[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("columns.name")}</TableHead>
                  <TableHead>{t("columns.category")}</TableHead>
                  <TableHead className="text-end">{t("columns.amount")}</TableHead>
                  <TableHead>{t("columns.status")}</TableHead>
                  {manage ? <TableHead className="text-end">{t("columns.actions")}</TableHead> : null}
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((item) => (
                  <TableRow key={item.id}>
                    <TableCell className="font-semibold whitespace-normal">{item.name}</TableCell>
                    <TableCell>{t(`categories.${item.category}`)}</TableCell>
                    <TableCell className="text-end">
                      <Money minor={item.amountMinor} currency={item.currencyCode} />
                    </TableCell>
                    <TableCell>
                      <Badge variant={item.active ? "secondary" : "outline"}>{item.active ? t("active") : t("retired")}</Badge>
                    </TableCell>
                    {manage ? (
                      <TableCell className="text-end">
                        <div className="flex justify-end gap-1">
                          <Button size="icon-sm" variant="ghost" aria-label={t("edit", { name: item.name })} onClick={() => setEditing(item)}>
                            <PencilIcon className="size-4" aria-hidden />
                          </Button>
                          <Button size="sm" variant="outline" disabled={retire.isPending} onClick={() => retire.mutate(item)}>
                            {item.active ? t("retire") : t("restore")}
                          </Button>
                        </div>
                      </TableCell>
                    ) : null}
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </ListBody>
      {editing !== null ? <ItemDialog item={editing === "new" ? null : editing} onClose={() => setEditing(null)} currency={school.country.currencyCode} /> : null}
    </div>
  );
}

function ItemDialog({ item, currency, onClose }: { item: FeeItem | null; currency: string; onClose: () => void }) {
  const t = useTranslations("school.fees.items");
  const tv = useTranslations("school.fees.validation");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const years = useYears();
  const [form, setForm] = useState<ItemForm>({
    name: item?.name ?? "",
    amount: item ? minorToInput(item.amountMinor, item.currencyCode) : "",
    category: item?.category ?? "TUITION",
    academicYearId: item?.academicYearId ?? "",
    academicPeriodId: item?.academicPeriodId ?? "",
  });
  const [errors, setErrors] = useState<Record<string, FormError>>({});
  const code = item?.currencyCode ?? currency;

  const save = useSubmit({
    mutationFn: async (_: void, idempotencyKey) => {
      const built = buildItem(form, code);
      if (!built.ok) throw new Error("invalid");
      const api = getBrowserApi();
      if (item) {
        return unwrap(
          await api.PATCH("/api/v1/schools/{schoolId}/fees/items/{itemId}", {
            params: { path: { schoolId: school.id, itemId: item.id } },
            body: { name: built.body.name, amountMinor: built.body.amountMinor },
          }),
        );
      }
      return unwrap(
        await api.POST("/api/v1/schools/{schoolId}/fees/items", {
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

  function submit() {
    const built = buildItem(form, code);
    if (!built.ok) {
      setErrors(built.errors);
      return;
    }
    setErrors({});
    save.mutate();
  }

  return (
    <FormDialog
      icon={TagIcon}
      title={item ? t("editTitle") : t("add")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? problem(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <FormField label={t("fields.name")} error={message("name")}>
        {(props) => <Input {...props} value={form.name} maxLength={MAX_NAME} onChange={(e) => setForm({ ...form, name: e.target.value })} />}
      </FormField>
      <FormField label={t("fields.amount", { currency: code })} hint={t("fields.amountHint")} error={message("amount") ?? message("amountMinor")}>
        {(props) => <Input {...props} inputMode="decimal" value={form.amount} onChange={(e) => setForm({ ...form, amount: e.target.value })} />}
      </FormField>
      {item ? null : (
        <>
          <SelectField
            label={t("fields.category")}
            value={form.category}
            onChange={(value) => setForm({ ...form, category: value as FeeCategory })}
            options={FEE_CATEGORIES.map((c) => ({ value: c, label: t(`categories.${c}`) }))}
          />
          <SelectField
            label={t("fields.year")}
            hint={t("fields.yearHint")}
            value={form.academicYearId}
            onChange={(value) => setForm({ ...form, academicYearId: value, academicPeriodId: "" })}
            noneLabel={t("fields.noYear")}
            options={(years.data ?? []).map((y) => ({ value: y.id, label: y.name }))}
          />
        </>
      )}
    </FormDialog>
  );
}
