"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, BanknoteIcon, CircleCheckIcon } from "lucide-react";
import { useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Link } from "@/i18n/navigation";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { localDateIn } from "@/lib/attendance/dates";
import { errorMessage } from "@/lib/console/errors";
import { isUuid } from "@/lib/feed/ids";
import { buildRecordRequest, emptyRecordForm, invoiceTakesPayment, REFERENCE_MAX, type RecordErrors, type RecordForm } from "@/lib/fees/payments";
import {
  FEES_GC_MS,
  fetchCredit,
  fetchStatement,
  fk,
  MANUAL_METHODS,
  type ManualPaymentMethod,
  type ManualPaymentRequest,
  type Statement,
} from "@/lib/fees/queries";
import { SP } from "@/lib/school/access";
import { useMoney, useProblemMessage } from "./fees-ui";
import { StudentSelect } from "./student-select";
import { useOnce } from "./use-once";

/**
 * The cashier's desk: record cash, a cheque or a deposit slip for one student. The student (and an invoice) may come from
 * the address as ids; the name, what is open and the credit are read from the API. Recording moves nothing: a second person
 * verifies it. The create carries an `Idempotency-Key`, so a retry after a lost answer cannot record the money twice.
 */
export function RecordPayment() {
  const t = useTranslations("school.fees.desk");
  const { school } = useSchool();
  const params = useSearchParams();
  const studentParam = params.get("studentId");
  const invoiceParam = params.get("invoiceId");
  const [studentId, setStudentId] = useState(isUuid(studentParam) ? studentParam : "");
  const base = `/s/${school.slug}/fees`;

  return (
    <RequirePermission anyOf={[SP.feesRecord]}>
      <div className="flex max-w-2xl flex-col gap-5">
        <Link href={`${base}/payments`} className="inline-flex min-h-11 items-center gap-2 self-start font-semibold text-primary underline-offset-4 hover:underline">
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
        <div>
          <h2 className="text-2xl font-bold">{t("title")}</h2>
          <p className="text-muted-foreground">{t("intro")}</p>
        </div>
        {studentId ? (
          <ForStudent
            key={studentId}
            studentId={studentId}
            initialInvoiceId={isUuid(invoiceParam) ? invoiceParam : ""}
            onChange={() => setStudentId("")}
          />
        ) : (
          <div className="flex flex-col gap-3">
            <StudentSelect label={t("student")} value={null} onChange={(student) => setStudentId(student?.id ?? "")} from="fees" />
            <p className="text-sm text-muted-foreground">
              {t("fromInvoice")}{" "}
              <Link href={base} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
                {t("openInvoices")}
              </Link>
            </p>
          </div>
        )}
      </div>
    </RequirePermission>
  );
}

function ForStudent({ studentId, initialInvoiceId, onChange }: { studentId: string; initialInvoiceId: string; onChange: () => void }) {
  const t = useTranslations("school.fees.desk");
  const { school } = useSchool();
  const money = useMoney();
  const statement = useQuery({
    queryKey: fk.statement(school.id, studentId),
    queryFn: () => fetchStatement(school.id, studentId),
    gcTime: FEES_GC_MS,
  });
  const credit = useQuery({
    queryKey: fk.credit(school.id, studentId),
    queryFn: () => fetchCredit(school.id, studentId),
    gcTime: FEES_GC_MS,
  });

  // A failed re-read after recording keeps the form (and what it just recorded) on screen.
  const data = statement.data;
  if (!data) {
    if (statement.isPending) return <LoadingRows rows={4} />;
    return <ErrorNotice message={errorMessage(statement.error, t("loadFailed"))} onRetry={() => void statement.refetch()} />;
  }

  return (
    <div className="flex flex-col gap-5">
      <Card className="shadow-none">
        <CardContent className="flex flex-wrap items-center justify-between gap-3">
          <div className="min-w-0">
            <p className="text-lg font-bold">{data.studentName}</p>
            {data.currencyCode ? (
              <p className="text-muted-foreground" data-testid="desk-open">
                {t("openBalance", { amount: money(data.totals.balanceMinor, data.currencyCode) })}
              </p>
            ) : (
              <p className="text-muted-foreground">{t("noInvoices")}</p>
            )}
            {credit.data?.balances.map((balance) => (
              <p key={balance.currencyCode} className="text-sm text-muted-foreground">
                {t("creditHeld", { amount: money(balance.balanceMinor, balance.currencyCode) })}
              </p>
            ))}
          </div>
          <Button variant="outline" size="sm" onClick={onChange}>
            {t("changeStudent")}
          </Button>
        </CardContent>
      </Card>
      <RecordFormFields statement={data} initialInvoiceId={initialInvoiceId} />
    </div>
  );
}

function RecordFormFields({ statement, initialInvoiceId }: { statement: Statement; initialInvoiceId: string }) {
  const t = useTranslations("school.fees.desk");
  const tm = useTranslations("school.fees.methods");
  const { school } = useSchool();
  const format = useFormatDate();
  const money = useMoney();
  const problem = useProblemMessage();
  const once = useOnce();
  const currency = school.country.currencyCode;
  const open = statement.invoices.filter((invoice) => invoiceTakesPayment(invoice.status));
  const [today] = useState(() => localDateIn(school.timezone, new Date()));
  const [form, setForm] = useState<RecordForm>(() =>
    emptyRecordForm(today, open.some((invoice) => invoice.id === initialInvoiceId) ? initialInvoiceId : ""),
  );
  const [errors, setErrors] = useState<RecordErrors>({});
  const [confirming, setConfirming] = useState<ManualPaymentRequest | null>(null);
  const [recorded, setRecorded] = useState<{ id: string; counted: boolean } | null>(null);
  const set = (patch: Partial<RecordForm>) => setForm((current) => ({ ...current, ...patch }));
  const base = `/s/${school.slug}/fees`;

  const record = useSubmit({
    mutationFn: async (request: ManualPaymentRequest, idempotencyKey) =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/manual-payments", {
          params: { path: { schoolId: school.id } },
          headers: { "Idempotency-Key": idempotencyKey },
          body: request,
        }),
      ),
    invalidate: [fk.all(school.id)],
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: (payment) => {
      setConfirming(null);
      // The API says whether it counts already (small cash of an open cash session) or waits for a second person.
      setRecorded({ id: payment.id, counted: payment.status === "VERIFIED" });
      setForm(emptyRecordForm(today));
    },
  });

  function review(event: React.FormEvent) {
    event.preventDefault();
    const built = buildRecordRequest(form, { studentId: statement.studentId, currency, today });
    setErrors(built.errors ?? {});
    if (!built.request) return;
    record.reset();
    setConfirming(built.request);
  }

  if (recorded) {
    return (
      <EmptyNotice
        icon={CircleCheckIcon}
        action={
          <div className="flex flex-wrap justify-center gap-2">
            <Button asChild>
              <Link href={`${base}/payments/${recorded.id}`}>{t("openPayment")}</Link>
            </Button>
            <Button variant="outline" onClick={() => setRecorded(null)}>
              {t("another")}
            </Button>
          </div>
        }
      >
        {recorded.counted ? t("doneCounted") : t("done")}
      </EmptyNotice>
    );
  }

  const target = confirming?.invoiceId ? (open.find((invoice) => invoice.id === confirming.invoiceId)?.number ?? "") : t("oldestFirst");

  return (
    <form noValidate onSubmit={review} className="flex flex-col gap-4">
      <SelectField
        label={t("invoice")}
        value={form.invoiceId}
        onChange={(invoiceId) => set({ invoiceId })}
        noneLabel={t("oldestFirst")}
        options={open.map((invoice) => ({
          value: invoice.id,
          label: t("invoiceOption", { number: invoice.number, amount: money(invoice.balanceMinor, invoice.currencyCode), date: format(invoice.dueDate) }),
        }))}
      />
      <SelectField
        label={t("method")}
        value={form.method}
        onChange={(method) => set({ method: method as ManualPaymentMethod })}
        options={MANUAL_METHODS.map((method) => ({ value: method, label: tm(method) }))}
      />
      <FormField label={t("amount", { currency })} hint={t("amountHint")} error={errors.amount ? t(`errors.${errors.amount}`) : null}>
        {(props) => <Input {...props} inputMode="decimal" autoComplete="off" value={form.amount} onChange={(e) => set({ amount: e.target.value })} />}
      </FormField>
      <FormField label={t("receivedOn")} error={errors.receivedOn ? t(`errors.${errors.receivedOn}`) : null}>
        {(props) => <Input {...props} type="date" max={today} value={form.receivedOn} onChange={(e) => set({ receivedOn: e.target.value })} />}
      </FormField>
      {form.method !== "CASH" ? (
        <FormField label={t("reference")} hint={t("referenceHint")} error={errors.reference ? t(`errors.${errors.reference}`) : null}>
          {(props) => (
            <Input {...props} autoComplete="off" maxLength={REFERENCE_MAX} value={form.reference} onChange={(e) => set({ reference: e.target.value })} />
          )}
        </FormField>
      ) : null}
      <CheckboxField label={t("allowCredit")} hint={t("allowCreditHint")} checked={form.allowCredit} onChange={(allowCredit) => set({ allowCredit })} />
      <Button type="submit" className="min-h-11 self-start">
        <BanknoteIcon className="size-4" aria-hidden />
        {t("review")}
      </Button>

      {confirming ? (
        <ConfirmDialog
          destructive={false}
          title={t("confirmTitle")}
          description={t(confirming.method === "CASH" ? "confirmBodyCash" : "confirmBody", {
            amount: money(confirming.amountMinor, currency),
            method: tm(confirming.method),
            date: format(confirming.receivedOn),
            name: statement.studentName,
            invoice: target,
          })}
          confirmLabel={t("confirm")}
          pending={record.isPending}
          error={record.isError ? problem(record.error, t("failed")) : null}
          onConfirm={() => once.run(() => record.mutate(confirming, { onSettled: once.release }))}
          onClose={() => setConfirming(null)}
        />
      ) : null}
    </form>
  );
}
