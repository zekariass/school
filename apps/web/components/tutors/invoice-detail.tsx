"use client";

import { useQuery } from "@tanstack/react-query";
import { PrinterIcon, ReceiptIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useMoney } from "@/components/fees/fees-ui";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader } from "@/components/school/page-header";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { ApiRequestError } from "@/lib/api-error";
import { knownProvider } from "@/lib/payments/labels";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { SUBSCRIPTION_GC_MS, fetchInvoice, invoiceKind, promotionOf, sk, voidReasonOf, type PlatformInvoice } from "@/lib/tutors/subscription";
import { InvoiceStatus } from "./invoice-parts";
import { PayInvoiceDialog } from "./pay-invoice-dialog";

/**
 * One invoice of the tutor. Once it is paid it is the receipt (number, period, amount, currency, paid date and the payment
 * provider), and the page prints cleanly (the bar and the buttons are left out). Everything shown is the API's, exactly as sent.
 */
export function InvoiceDetail({ invoiceId }: { invoiceId: string }) {
  const t = useTranslations("tutors.subscription");
  const query = useQuery({ queryKey: sk.invoice(invoiceId), queryFn: () => fetchInvoice(invoiceId), gcTime: SUBSCRIPTION_GC_MS, retry: false });

  // Another tutor's invoice and an unknown one are both "nothing here" (the API answers 404).
  if (query.error instanceof ApiRequestError && query.error.status === 404) return <NothingHere homeHref="/tutor/invoices" />;
  if (query.isError) return <ErrorNotice message={errorMessage(query.error, t("invoices.loadFailed"))} onRetry={() => void query.refetch()} />;
  if (!query.data) return <LoadingRows rows={4} />;
  return <InvoicePage invoice={query.data} />;
}

export function InvoicePage({ invoice }: { invoice: PlatformInvoice }) {
  const t = useTranslations("tutors.subscription");
  const kind = invoiceKind(invoice);
  const [paying, setPaying] = useState(0);

  return (
    <div className="flex flex-col gap-6" data-testid="tutor-invoice" data-kind={kind}>
      <PageHeader
        icon={ReceiptIcon}
        title={kind === "paid" ? t("invoice.receiptTitle", { number: invoice.invoiceNo }) : t("invoice.title", { number: invoice.invoiceNo })}
        description={kind === "paid" ? t("invoice.receiptHint") : undefined}
        actions={<InvoiceStatus invoice={invoice} />}
      />
      <InvoiceFacts invoice={invoice} />
      <div className="flex flex-wrap items-center gap-3 print:hidden">
        {kind === "open" ? (
          <Button type="button" className="min-h-11" onClick={() => setPaying((n) => n + 1)} data-testid="tutor-invoice-pay">
            <WalletIcon className="size-4" aria-hidden />
            {t("action.pay")}
          </Button>
        ) : null}
        {kind === "paid" ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => window.print()} data-testid="tutor-invoice-print">
            <PrinterIcon className="size-4" aria-hidden />
            {t("invoice.print")}
          </Button>
        ) : null}
        <Button asChild variant="outline" className="min-h-11">
          <Link href="/tutor/invoices">{t("invoice.back")}</Link>
        </Button>
      </div>
      {paying > 0 ? <PayInvoiceDialog key={paying} invoice={invoice} onClose={() => setPaying(0)} /> : null}
    </div>
  );
}

/** The facts of an invoice or receipt, in the order a receipt is read. */
export function InvoiceFacts({ invoice }: { invoice: PlatformInvoice }) {
  const t = useTranslations("tutors.subscription.invoice");
  const tp = useTranslations("common.paymentProviders");
  const money = useMoney();
  const formatDate = useFormatDate();
  const formatInstant = useFormatInstant();
  const kind = invoiceKind(invoice);
  const promotion = promotionOf(invoice);
  const reason = kind === "void" ? voidReasonOf(invoice) : null;

  const rows: { key: string; label: string; value: React.ReactNode }[] = [
    { key: "number", label: t("fields.number"), value: invoice.invoiceNo },
    { key: "service", label: t("fields.service"), value: t("service") },
    { key: "period", label: t("fields.period"), value: t("periodValue", { from: formatDate(invoice.periodStart), to: formatDate(invoice.periodEnd) }) },
    ...(typeof invoice.amountMinor === "number"
      ? [{ key: "amount", label: kind === "paid" ? t("fields.amountPaid") : t("fields.amount"), value: <span className="text-xl font-bold tabular-nums">{money(invoice.amountMinor, invoice.currencyCode)}</span> }]
      : []),
    ...(promotion ? [{ key: "promotion", label: t("fields.promotion"), value: t("promotionValue", { standard: money(promotion.standardMinor, invoice.currencyCode) }) }] : []),
    { key: "issued", label: t("fields.issued"), value: formatInstant(invoice.issuedAt) },
    ...(kind === "open" || kind === "expired" ? [{ key: "due", label: t("fields.due"), value: formatDate(invoice.dueDate) }] : []),
    ...(kind === "paid" && invoice.paidAt ? [{ key: "paid", label: t("fields.paid"), value: formatInstant(invoice.paidAt) }] : []),
    ...(kind === "paid" && invoice.providerCode ? [{ key: "provider", label: t("fields.provider"), value: tp(knownProvider(invoice.providerCode)) }] : []),
    ...(invoice.voidedAt ? [{ key: "voided", label: t("fields.voided"), value: formatInstant(invoice.voidedAt) }] : []),
    ...(reason ? [{ key: "reason", label: t("fields.reason"), value: t(`reason.${reason}`) }] : []),
  ];

  return (
    <Card className="print:border-0 print:shadow-none">
      <CardContent>
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-[minmax(10rem,14rem)_1fr]" data-testid="tutor-invoice-facts">
          {rows.map((row) => (
            <div key={row.key} className="contents" data-fact={row.key}>
              <dt className="text-sm text-muted-foreground">{row.label}</dt>
              <dd className="font-medium">{row.value}</dd>
            </div>
          ))}
        </dl>
      </CardContent>
    </Card>
  );
}
