"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, BanIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage } from "@/lib/console/errors";
import { canManageFees, canRecordPayments } from "@/lib/fees/access";
import { invoiceTakesPayment } from "@/lib/fees/payments";
import { CANCEL_REASONS, FEES_GC_MS, fetchInvoice, fk, type CancelReason } from "@/lib/fees/queries";
import { invoiceCanCancel } from "@/lib/fees/view";
import { UseCreditButton } from "./credit-dialogs";
import { InvoiceStatusBadge, useProblemMessage } from "./fees-ui";
import { InvoiceBody } from "./invoice-parts";

/** One invoice of the school with its lines and instalments; cancel it (with a reason code) while nothing is paid on it. */
export function InvoiceDetail({ invoiceId }: { invoiceId: string }) {
  const t = useTranslations("school.fees.invoice");
  const { school, permissions } = useSchool();
  const format = useFormatDate();
  const [cancelling, setCancelling] = useState(false);
  const invoice = useQuery({
    queryKey: fk.invoice(school.id, invoiceId),
    queryFn: () => fetchInvoice(school.id, invoiceId),
    gcTime: FEES_GC_MS,
  });
  const base = `/s/${school.slug}/fees`;

  if (invoice.isPending) return <LoadingRows rows={5} />;
  if (invoice.isError) return <ErrorNotice message={errorMessage(invoice.error, t("loadFailed"))} onRetry={() => void invoice.refetch()} />;
  const data = invoice.data;

  return (
    <div className="flex flex-col gap-6">
      <Link href={base} className="inline-flex min-h-11 items-center gap-2 self-start font-semibold text-primary underline-offset-4 hover:underline">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h2 className="text-2xl font-bold">{t("title", { number: data.number })}</h2>
          <p className="text-muted-foreground">
            <Link href={`${base}/students/${data.studentId}`} className="font-semibold underline-offset-4 hover:underline">
              {data.studentName}
            </Link>
            {" · "}
            {t("issued", { date: format(data.issueDate) })}
            {" · "}
            {t("due", { date: format(data.dueDate) })}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <InvoiceStatusBadge status={data.status} />
          {canRecordPayments(permissions) && invoiceTakesPayment(data.status) ? (
            <Button asChild>
              <Link href={`${base}/payments/new?studentId=${data.studentId}&invoiceId=${data.id}`}>{t("recordPayment")}</Link>
            </Button>
          ) : null}
          <UseCreditButton invoice={data} />
          {canManageFees(permissions) && invoiceCanCancel(data) ? (
            <Button variant="outline" onClick={() => setCancelling(true)}>
              <BanIcon className="size-4" aria-hidden />
              {t("cancel")}
            </Button>
          ) : null}
        </div>
      </div>
      <p className="text-sm">
        <Link href={`${base}/receipts?studentId=${data.studentId}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
          {t("studentReceipts")}
        </Link>
      </p>
      {data.runId ? (
        <p className="text-sm">
          <Link href={`${base}/runs/${data.runId}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
            {t("ofRun")}
          </Link>
        </p>
      ) : null}
      <InvoiceBody currency={data.currencyCode} lines={data.lines} installments={data.installments} totals={data} />
      {cancelling ? <CancelDialog invoiceId={invoiceId} onClose={() => setCancelling(false)} /> : null}
    </div>
  );
}

function CancelDialog({ invoiceId, onClose }: { invoiceId: string; onClose: () => void }) {
  const t = useTranslations("school.fees.invoice");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const [reason, setReason] = useState<CancelReason>("ERROR");
  const cancel = useSubmit({
    mutationFn: async () =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/invoices/{invoiceId}/cancel", {
          params: { path: { schoolId: school.id, invoiceId } },
          body: { reasonCode: reason },
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("cancelled"),
    errorFallback: t("cancelFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  return (
    <FormDialog
      icon={BanIcon}
      title={t("cancelTitle")}
      description={t("cancelBody")}
      submitLabel={t("cancelConfirm")}
      pending={cancel.isPending}
      error={cancel.isError ? problem(cancel.error, t("cancelFailed")) : null}
      onSubmit={() => cancel.mutate()}
      onClose={onClose}
    >
      <SelectField
        label={t("reason")}
        value={reason}
        onChange={(value) => setReason(value as CancelReason)}
        options={CANCEL_REASONS.map((code) => ({ value: code, label: t(`reasons.${code}`) }))}
      />
    </FormDialog>
  );
}
