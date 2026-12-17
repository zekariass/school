"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { HandCoinsIcon, Undo2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { localDateIn } from "@/lib/attendance/dates";
import { errorMessage } from "@/lib/console/errors";
import { canRecordPayments } from "@/lib/fees/access";
import {
  buildReturnRequest,
  buildUseRequest,
  emptyReturnForm,
  freeBalances,
  type ReturnErrors,
  type ReturnForm,
  type UseErrors,
  type UseForm,
} from "@/lib/fees/credit";
import { invoiceTakesPayment, REFERENCE_MAX } from "@/lib/fees/payments";
import {
  CREDIT_RETURN_METHODS,
  FEES_GC_MS,
  fetchCredit,
  fetchInvoice,
  fetchStatement,
  fk,
  type CreditApplicationRequest,
  type CreditReturnMethod,
  type CreditReturnRequest,
  type Invoice,
} from "@/lib/fees/queries";
import { useMoney, useProblemMessage } from "./fees-ui";
import { useOnce } from "./use-once";

/**
 * The two requests a bursar can make of a student's credit (D47): pay one of the student's open invoices from it, or record
 * money handed back to the family. Neither moves anything: a second person decides. Every amount shown is the API's, and
 * whether the typed one fits is the API's answer (`fee.credit_insufficient`, `fee.credit_more_than_open`). Both creates carry
 * an `Idempotency-Key`, so a retry after a lost answer cannot ask twice.
 */
function useStudentCredit(studentId: string) {
  const { school } = useSchool();
  return useQuery({ queryKey: fk.credit(school.id, studentId), queryFn: () => fetchCredit(school.id, studentId), gcTime: FEES_GC_MS });
}

export function UseCreditDialog({ studentId, invoiceId = "", onClose }: { studentId: string; invoiceId?: string; onClose: () => void }) {
  const t = useTranslations("school.fees.useCredit");
  const { school } = useSchool();
  const format = useFormatDate();
  const money = useMoney();
  const problem = useProblemMessage();
  const client = useQueryClient();
  const once = useOnce();
  const credit = useStudentCredit(studentId);
  const statement = useQuery({ queryKey: fk.statement(school.id, studentId), queryFn: () => fetchStatement(school.id, studentId), gcTime: FEES_GC_MS });
  const [form, setForm] = useState<UseForm>({ invoiceId, amount: "" });
  const [errors, setErrors] = useState<UseErrors>({});
  const free = freeBalances(credit.data?.balances ?? []);
  const invoices = (statement.data?.invoices ?? []).filter(
    (invoice) => invoiceTakesPayment(invoice.status) && free.some((balance) => balance.currencyCode === invoice.currencyCode),
  );
  const chosen = invoices.find((invoice) => invoice.id === form.invoiceId);

  // What a further use may still ask of the chosen invoice, as the API computes it (what waits is already taken off).
  const detail = useQuery({
    queryKey: fk.invoice(school.id, chosen?.id ?? ""),
    queryFn: () => fetchInvoice(school.id, chosen?.id ?? ""),
    enabled: !!chosen,
    gcTime: FEES_GC_MS,
  });

  const ask = useSubmit({
    mutationFn: async (body: CreditApplicationRequest, idempotencyKey) =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/credit-applications", {
          params: { path: { schoolId: school.id } },
          headers: { "Idempotency-Key": idempotencyKey },
          body,
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("done"),
    errorFallback: t("failed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: onClose,
  });

  function submit() {
    const built = buildUseRequest({ ...form, invoiceId: chosen?.id ?? "" }, { studentId, currency: chosen?.currencyCode });
    setErrors(built.errors ?? {});
    if (!built.request) return;
    const body = built.request;
    // A refusal may mean the credit or the invoice changed meanwhile: they are read again.
    once.run(() => ask.mutate(body, { onError: () => void client.invalidateQueries({ queryKey: fk.all(school.id) }), onSettled: once.release }));
  }

  const loading = credit.isPending || statement.isPending;
  const failed = (!credit.data && credit.isError) || (!statement.data && statement.isError);

  return (
    <FormDialog
      icon={HandCoinsIcon}
      title={t("title")}
      description={t("body")}
      submitLabel={t("submit")}
      pending={ask.isPending}
      error={ask.isError ? problem(ask.error, t("failed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      {loading ? (
        <LoadingRows rows={2} />
      ) : failed ? (
        <ErrorNotice message={errorMessage(credit.error ?? statement.error, t("loadFailed"))} />
      ) : (
        <>
          {credit.data?.balances.map((balance) => (
            <p key={balance.currencyCode} className="text-sm font-semibold">
              {t("free", { amount: money(balance.availableMinor ?? balance.balanceMinor, balance.currencyCode) })}
            </p>
          ))}
          {invoices.length === 0 ? (
            <p role="status" className="text-sm text-muted-foreground">
              {t("noInvoices")}
            </p>
          ) : (
            <>
              <SelectField
                label={t("invoice")}
                value={chosen?.id ?? ""}
                onChange={(value) => setForm((current) => ({ ...current, invoiceId: value }))}
                placeholder={t("pickInvoice")}
                error={errors.invoiceId ? t("errors.invoice") : null}
                options={invoices.map((invoice) => ({
                  value: invoice.id,
                  label: t("invoiceOption", { number: invoice.number, amount: money(invoice.balanceMinor, invoice.currencyCode), date: format(invoice.dueDate) }),
                }))}
              />
              {chosen && detail.data ? (
                <p role="status" className="text-sm text-muted-foreground">
                  {t("openAfterPending", { amount: money(detail.data.openAfterPendingMinor, chosen.currencyCode) })}
                </p>
              ) : null}
              <FormField
                label={t("amount", { currency: chosen?.currencyCode ?? free[0]?.currencyCode ?? school.country.currencyCode })}
                hint={t("amountHint")}
                error={errors.amount ? t(`errors.${errors.amount}`) : null}
              >
                {(props) => (
                  <Input {...props} inputMode="decimal" autoComplete="off" value={form.amount} onChange={(e) => setForm((current) => ({ ...current, amount: e.target.value }))} />
                )}
              </FormField>
            </>
          )}
        </>
      )}
    </FormDialog>
  );
}

export function ReturnCreditDialog({ studentId, onClose }: { studentId: string; onClose: () => void }) {
  const tr = useTranslations("school.fees.returnCredit");
  const tm = useTranslations("school.fees.returnMethods");
  const { school } = useSchool();
  const money = useMoney();
  const problem = useProblemMessage();
  const client = useQueryClient();
  const once = useOnce();
  const credit = useStudentCredit(studentId);
  const currency = school.country.currencyCode;
  const [today] = useState(() => localDateIn(school.timezone, new Date()));
  const [form, setForm] = useState<ReturnForm>(() => emptyReturnForm(today));
  const [errors, setErrors] = useState<ReturnErrors>({});
  const set = (patch: Partial<ReturnForm>) => setForm((current) => ({ ...current, ...patch }));

  const record = useSubmit({
    mutationFn: async (body: CreditReturnRequest, idempotencyKey) =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/credit-returns", {
          params: { path: { schoolId: school.id } },
          headers: { "Idempotency-Key": idempotencyKey },
          body,
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: tr("done"),
    errorFallback: tr("failed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: onClose,
  });

  function submit() {
    const built = buildReturnRequest(form, { studentId, currency, today });
    setErrors(built.errors ?? {});
    if (!built.request) return;
    const body = built.request;
    once.run(() => record.mutate(body, { onError: () => void client.invalidateQueries({ queryKey: fk.all(school.id) }), onSettled: once.release }));
  }

  return (
    <FormDialog
      icon={Undo2Icon}
      title={tr("title")}
      description={tr("body")}
      submitLabel={tr("submit")}
      pending={record.isPending}
      error={record.isError ? problem(record.error, tr("failed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      {!credit.data && credit.isError ? <ErrorNotice message={errorMessage(credit.error, tr("loadFailed"))} /> : null}
      {credit.data?.balances.map((balance) => (
        <p key={balance.currencyCode} className="text-sm font-semibold">
          {tr("free", { amount: money(balance.availableMinor ?? balance.balanceMinor, balance.currencyCode) })}
        </p>
      ))}
      <SelectField
        label={tr("method")}
        value={form.method}
        onChange={(method) => set({ method: method as CreditReturnMethod })}
        options={CREDIT_RETURN_METHODS.map((method) => ({ value: method, label: tm(method) }))}
      />
      <FormField label={tr("amount", { currency })} hint={tr("amountHint")} error={errors.amount ? tr(`errors.${errors.amount}`) : null}>
        {(props) => <Input {...props} inputMode="decimal" autoComplete="off" value={form.amount} onChange={(e) => set({ amount: e.target.value })} />}
      </FormField>
      <FormField label={tr("returnedOn")} error={errors.returnedOn ? tr(`errors.${errors.returnedOn}`) : null}>
        {(props) => <Input {...props} type="date" max={today} value={form.returnedOn} onChange={(e) => set({ returnedOn: e.target.value })} />}
      </FormField>
      <FormField label={tr("reference")} hint={tr("referenceHint")} error={errors.reference ? tr(`errors.${errors.reference}`) : null}>
        {(props) => <Input {...props} autoComplete="off" maxLength={REFERENCE_MAX} value={form.reference} onChange={(e) => set({ reference: e.target.value })} />}
      </FormField>
    </FormDialog>
  );
}

/** On an open invoice: "Pay from credit", shown to a bursar only while the API says the student has credit free in its currency. */
export function UseCreditButton({ invoice }: { invoice: Pick<Invoice, "id" | "studentId" | "status" | "currencyCode"> }) {
  const { permissions } = useSchool();
  if (!canRecordPayments(permissions) || !invoiceTakesPayment(invoice.status)) return null;
  return <FreeCreditButton invoice={invoice} />;
}

function FreeCreditButton({ invoice }: { invoice: Pick<Invoice, "id" | "studentId" | "currencyCode"> }) {
  const t = useTranslations("school.fees.useCredit");
  const credit = useStudentCredit(invoice.studentId);
  const [open, setOpen] = useState(false);
  const offered = freeBalances(credit.data?.balances ?? []).some((balance) => balance.currencyCode === invoice.currencyCode);
  return (
    <>
      {offered ? (
        <Button variant="outline" onClick={() => setOpen(true)}>
          <HandCoinsIcon className="size-4" aria-hidden />
          {t("action")}
        </Button>
      ) : null}
      {open ? <UseCreditDialog studentId={invoice.studentId} invoiceId={invoice.id} onClose={() => setOpen(false)} /> : null}
    </>
  );
}
