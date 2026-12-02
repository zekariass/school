"use client";

import { CalendarClockIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { CheckboxField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { fieldErrors } from "@/lib/console/errors";
import { canManageFees } from "@/lib/fees/access";
import { buildPlan, MAX_INSTALLMENTS, MAX_NAME, planTotalBps, type PlanForm, type PlanRowForm, type FormError } from "@/lib/fees/forms";
import { bpsToPercent, formatPercent } from "@/lib/fees/money";
import { fetchPlans, fk, type PaymentPlan } from "@/lib/fees/queries";
import { ListBody, useFeeList, useProblemMessage } from "./fees-ui";

/** Payment plans: the instalments one invoice is split into (their shares add up to 100 percent). */
export function PlansView() {
  const t = useTranslations("school.fees.plans");
  const locale = useLocale();
  const { school, permissions } = useSchool();
  const manage = canManageFees(permissions);
  const [showRetired, setShowRetired] = useState(false);
  const [adding, setAdding] = useState(false);
  const filters = showRetired ? {} : { active: true };
  const list = useFeeList(fk.plans(school.id, filters), (cursor) => fetchPlans(school.id, filters, cursor));
  const toggle = useSubmit({
    mutationFn: async (plan: PaymentPlan) =>
      unwrap(
        await getBrowserApi().PATCH("/api/v1/schools/{schoolId}/fees/payment-plans/{planId}", {
          params: { path: { schoolId: school.id, planId: plan.id } },
          body: { active: !plan.active },
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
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
      <CheckboxField label={t("showRetired")} checked={showRetired} onChange={setShowRetired} />
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={CalendarClockIcon} emptyAction={add}>
        {(rows: PaymentPlan[]) => (
          <ul className="grid gap-3 md:grid-cols-2">
            {rows.map((plan) => (
              <li key={plan.id}>
                <Card className="h-full shadow-none">
                  <CardContent className="flex h-full flex-col gap-3">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <h2 className="text-lg font-bold">{plan.name}</h2>
                      <Badge variant={plan.active ? "secondary" : "outline"}>{plan.active ? t("active") : t("retired")}</Badge>
                    </div>
                    <ol className="flex flex-col gap-1 text-sm">
                      {plan.installments.map((share, index) => (
                        <li key={index} className="flex justify-between gap-3">
                          <span>{t("installment", { number: index + 1, days: share.dueOffsetDays })}</span>
                          <span className="font-semibold tabular-nums">{formatPercent(share.shareBps, locale)}</span>
                        </li>
                      ))}
                    </ol>
                    {manage ? (
                      <div className="mt-auto pt-1">
                        <Button size="sm" variant="outline" disabled={toggle.isPending} onClick={() => toggle.mutate(plan)}>
                          {plan.active ? t("retire") : t("restore")}
                        </Button>
                      </div>
                    ) : null}
                  </CardContent>
                </Card>
              </li>
            ))}
          </ul>
        )}
      </ListBody>
      {adding ? <PlanDialog onClose={() => setAdding(false)} /> : null}
    </div>
  );
}

const EMPTY_ROW: PlanRowForm = { dueOffsetDays: "0", percent: "" };

function PlanDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("school.fees.plans");
  const tv = useTranslations("school.fees.validation");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const [form, setForm] = useState<PlanForm>({
    name: "",
    rows: [
      { dueOffsetDays: "0", percent: "50" },
      { dueOffsetDays: "30", percent: "50" },
    ],
  });
  const [errors, setErrors] = useState<Record<string, FormError>>({});
  const total = planTotalBps(form.rows);

  const save = useSubmit({
    mutationFn: async (_: void, idempotencyKey) => {
      const built = buildPlan(form);
      if (!built.ok) throw new Error("invalid");
      return unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/payment-plans", {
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

  function setRow(index: number, patch: Partial<PlanRowForm>) {
    setForm({ ...form, rows: form.rows.map((row, i) => (i === index ? { ...row, ...patch } : row)) });
  }

  function submit() {
    const built = buildPlan(form);
    if (!built.ok) {
      setErrors(built.errors);
      return;
    }
    setErrors({});
    save.mutate();
  }

  return (
    <FormDialog
      icon={CalendarClockIcon}
      title={t("add")}
      description={t("dialogHint")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? problem(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <FormField label={t("fields.name")} error={message("name")}>
        {(props) => <Input {...props} value={form.name} maxLength={MAX_NAME} onChange={(e) => setForm({ ...form, name: e.target.value })} />}
      </FormField>
      <fieldset className="flex flex-col gap-3">
        <legend className="mb-1 text-sm font-medium">{t("fields.installments")}</legend>
        {form.rows.map((row, index) => (
          <div key={index} className="grid grid-cols-[1fr_1fr_auto] items-start gap-2">
            <FormField label={t("fields.days", { number: index + 1 })} error={message(`rows.${index}.days`)}>
              {(props) => <Input {...props} inputMode="numeric" value={row.dueOffsetDays} onChange={(e) => setRow(index, { dueOffsetDays: e.target.value })} />}
            </FormField>
            <FormField label={t("fields.percent", { number: index + 1 })} error={message(`rows.${index}.percent`)}>
              {(props) => <Input {...props} inputMode="decimal" value={row.percent} onChange={(e) => setRow(index, { percent: e.target.value })} />}
            </FormField>
            <Button
              type="button"
              size="icon"
              variant="ghost"
              className="mt-6"
              aria-label={t("removeInstallment", { number: index + 1 })}
              disabled={form.rows.length <= 1}
              onClick={() => setForm({ ...form, rows: form.rows.filter((_, i) => i !== index) })}
            >
              <Trash2Icon className="size-4" aria-hidden />
            </Button>
          </div>
        ))}
        {message("rows") ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {message("rows")}
          </p>
        ) : null}
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Button type="button" variant="outline" size="sm" disabled={form.rows.length >= MAX_INSTALLMENTS} onClick={() => setForm({ ...form, rows: [...form.rows, { ...EMPTY_ROW }] })}>
            <PlusIcon className="size-4" aria-hidden />
            {t("addInstallment")}
          </Button>
          <p className="text-sm font-semibold tabular-nums" role="status">
            {t("total", { percent: bpsToPercent(total) })}
          </p>
        </div>
        {message("total") ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {message("total")}
          </p>
        ) : null}
      </fieldset>
    </FormDialog>
  );
}
