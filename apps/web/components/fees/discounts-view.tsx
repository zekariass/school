"use client";

import { PercentIcon, PlusIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage, fieldErrors } from "@/lib/console/errors";
import { canManageFees } from "@/lib/fees/access";
import { buildDiscount, type DiscountForm, type FormError } from "@/lib/fees/forms";
import { formatPercent } from "@/lib/fees/money";
import { DISCOUNT_REASONS, fetchDiscounts, fk, type Discount, type DiscountReason } from "@/lib/fees/queries";
import { ListBody, Money, useFeeList, useProblemMessage } from "./fees-ui";
import { useItemOptions } from "./lookups";
import { StudentSelect } from "./student-select";

/**
 * Discounts: a percentage or a fixed amount, on one fee item or on every line, with a reason code. The reason is shown to
 * finance staff only (the API never sends it to guardians or teachers).
 */
export function DiscountsView() {
  const t = useTranslations("school.fees.discounts");
  const locale = useLocale();
  const { school, permissions } = useSchool();
  const manage = canManageFees(permissions);
  const format = useFormatDate();
  const [status, setStatus] = useState("ACTIVE");
  const [adding, setAdding] = useState(false);
  const [ending, setEnding] = useState<Discount | null>(null);
  const items = useItemOptions(false);
  const filters = status ? { status: status as "ACTIVE" | "ENDED" } : {};
  const list = useFeeList(fk.discounts(school.id, filters), (cursor) => fetchDiscounts(school.id, filters, cursor));
  const itemName = (id?: string) => (id ? items.data?.items.find((i) => i.id === id)?.name : undefined);
  const end = useSubmit({
    mutationFn: async (discount: Discount) =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/discounts/{discountId}/end", {
          params: { path: { schoolId: school.id, discountId: discount.id } },
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("ended"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => setEnding(null),
  });
  const add = manage ? (
    <Button onClick={() => setAdding(true)}>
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
      <div className="max-w-xs">
        <SelectField
          label={t("filters.status")}
          value={status}
          onChange={setStatus}
          noneLabel={t("filters.all")}
          options={[
            { value: "ACTIVE", label: t("status.ACTIVE") },
            { value: "ENDED", label: t("status.ENDED") },
          ]}
        />
      </div>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={PercentIcon} emptyAction={add}>
        {(rows: Discount[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("columns.student")}</TableHead>
                  <TableHead>{t("columns.value")}</TableHead>
                  <TableHead>{t("columns.appliesTo")}</TableHead>
                  <TableHead>{t("columns.reason")}</TableHead>
                  <TableHead>{t("columns.valid")}</TableHead>
                  <TableHead>{t("columns.status")}</TableHead>
                  {manage ? <TableHead className="text-end">{t("columns.actions")}</TableHead> : null}
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((discount) => (
                  <TableRow key={discount.id}>
                    <TableCell className="font-semibold whitespace-normal">{discount.studentName}</TableCell>
                    <TableCell className="tabular-nums">
                      {discount.type === "PERCENT" ? (
                        formatPercent(discount.valueBps ?? 0, locale)
                      ) : (
                        <Money minor={discount.amountMinor ?? 0} currency={school.country.currencyCode} />
                      )}
                    </TableCell>
                    <TableCell className="whitespace-normal">{itemName(discount.feeItemId) ?? t("everyLine")}</TableCell>
                    <TableCell>{t(`reasons.${discount.reasonCode}`)}</TableCell>
                    <TableCell className="whitespace-normal">
                      {format(discount.validFrom)}
                      {discount.validTo ? ` – ${format(discount.validTo)}` : ` – ${t("openEnded")}`}
                    </TableCell>
                    <TableCell>
                      <Badge variant={discount.status === "ACTIVE" ? "secondary" : "outline"}>{discount.status === "ACTIVE" ? t("status.ACTIVE") : t("status.ENDED")}</Badge>
                    </TableCell>
                    {manage ? (
                      <TableCell className="text-end">
                        {discount.status === "ACTIVE" ? (
                          <Button size="sm" variant="outline" onClick={() => setEnding(discount)}>
                            {t("end")}
                          </Button>
                        ) : null}
                      </TableCell>
                    ) : null}
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </ListBody>
      {adding ? <DiscountDialog onClose={() => setAdding(false)} /> : null}
      {ending ? (
        <ConfirmDialog
          title={t("endTitle", { name: ending.studentName })}
          description={t("endBody")}
          confirmLabel={t("end")}
          pending={end.isPending}
          error={end.isError ? errorMessage(end.error, t("saveFailed")) : null}
          onConfirm={() => end.mutate(ending)}
          onClose={() => setEnding(null)}
        />
      ) : null}
    </div>
  );
}

function DiscountDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("school.fees.discounts");
  const tv = useTranslations("school.fees.validation");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const items = useItemOptions();
  const currency = school.country.currencyCode;
  const [student, setStudent] = useState<{ id: string; name: string } | null>(null);
  const [form, setForm] = useState<Omit<DiscountForm, "studentId">>({
    type: "PERCENT",
    percent: "",
    amount: "",
    feeItemId: "",
    reasonCode: "SIBLING",
    validFrom: "",
    validTo: "",
  });
  const [errors, setErrors] = useState<Record<string, FormError>>({});
  const full = (): DiscountForm => ({ ...form, studentId: student?.id ?? "" });

  const save = useSubmit({
    mutationFn: async (_: void, idempotencyKey) => {
      const built = buildDiscount(full(), currency);
      if (!built.ok) throw new Error("invalid");
      return unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/discounts", {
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
    const built = buildDiscount(full(), currency);
    if (!built.ok) {
      setErrors(built.errors);
      return;
    }
    setErrors({});
    save.mutate();
  }

  return (
    <FormDialog
      icon={PercentIcon}
      title={t("add")}
      description={t("addHint")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? problem(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <StudentSelect label={t("fields.student")} value={student} onChange={setStudent} error={message("studentId")} from="fees" />
      <SelectField
        label={t("fields.type")}
        value={form.type}
        onChange={(value) => setForm({ ...form, type: value as DiscountForm["type"] })}
        options={[
          { value: "PERCENT", label: t("types.PERCENT") },
          { value: "FIXED", label: t("types.FIXED") },
        ]}
      />
      {form.type === "PERCENT" ? (
        <FormField label={t("fields.percent")} error={message("percent") ?? message("valueBps")}>
          {(props) => <Input {...props} inputMode="decimal" value={form.percent} onChange={(e) => setForm({ ...form, percent: e.target.value })} />}
        </FormField>
      ) : (
        <FormField label={t("fields.amount", { currency })} hint={t("fields.amountHint")} error={message("amount") ?? message("amountMinor")}>
          {(props) => <Input {...props} inputMode="decimal" value={form.amount} onChange={(e) => setForm({ ...form, amount: e.target.value })} />}
        </FormField>
      )}
      <SelectField
        label={t("fields.item")}
        hint={t("fields.itemHint")}
        value={form.feeItemId}
        onChange={(value) => setForm({ ...form, feeItemId: value })}
        noneLabel={t("everyLine")}
        options={(items.data?.items ?? []).map((i) => ({ value: i.id, label: i.name }))}
      />
      <SelectField
        label={t("fields.reason")}
        value={form.reasonCode}
        onChange={(value) => setForm({ ...form, reasonCode: value as DiscountReason })}
        options={DISCOUNT_REASONS.map((code) => ({ value: code, label: t(`reasons.${code}`) }))}
      />
      <div className="grid gap-4 sm:grid-cols-2">
        <FormField label={t("fields.validFrom")} error={message("validFrom")}>
          {(props) => <Input {...props} type="date" value={form.validFrom} onChange={(e) => setForm({ ...form, validFrom: e.target.value })} />}
        </FormField>
        <FormField label={t("fields.validTo")} hint={t("fields.validToHint")} error={message("validTo")}>
          {(props) => <Input {...props} type="date" value={form.validTo} onChange={(e) => setForm({ ...form, validTo: e.target.value })} />}
        </FormField>
      </div>
    </FormDialog>
  );
}
