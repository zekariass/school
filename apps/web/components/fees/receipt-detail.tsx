"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { FEES_GC_MS, fetchReceipt, fk } from "@/lib/fees/queries";
import { ReceiptStatusBadge } from "./fees-ui";
import { ReceiptBody } from "./receipt-body";
import { ReceiptPdfButton } from "./receipt-pdf-button";

/** One receipt of the school: what it paid, and when it was voided and why (finance staff only see the reason). */
export function ReceiptDetail({ receiptId }: { receiptId: string }) {
  const t = useTranslations("school.fees.receipt");
  const tm = useTranslations("school.fees.methods");
  const tv = useTranslations("school.fees.payment.voidReasons");
  const { school } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const receipt = useQuery({ queryKey: fk.receipt(school.id, receiptId), queryFn: () => fetchReceipt(school.id, receiptId), gcTime: FEES_GC_MS });
  const base = `/s/${school.slug}/fees`;

  if (receipt.isPending) return <LoadingRows rows={5} />;
  if (receipt.isError) return <ErrorNotice message={errorMessage(receipt.error, t("loadFailed"))} onRetry={() => void receipt.refetch()} />;
  const data = receipt.data;

  return (
    <div className="flex flex-col gap-6">
      <Link href={`${base}/receipts`} className="inline-flex min-h-11 items-center gap-2 self-start font-semibold text-primary underline-offset-4 hover:underline">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h2 className="text-2xl font-bold">{t("title", { number: data.number })}</h2>
          <p className="text-muted-foreground">
            <Link href={`${base}/students/${data.studentId}`} className="inline-flex min-h-11 items-center font-semibold underline-offset-4 hover:underline">
              {data.studentName}
            </Link>
          </p>
          <p className="text-sm text-muted-foreground">
            {t("issued", { date: formatInstant(data.issuedAt) })} · {tm(data.method)}
          </p>
        </div>
        <ReceiptStatusBadge status={data.status} />
      </div>
      {data.status === "VOIDED" ? (
        <p className="rounded-2xl bg-destructive/10 p-4 text-sm font-medium text-destructive">
          {data.voidedAt ? t("voided", { date: formatInstant(data.voidedAt) }) : t("voidedNoDate")}
          {data.voidReasonCode ? ` ${t("voidReason", { reason: tv(data.voidReasonCode) })}` : ""}
        </p>
      ) : null}
      <ReceiptBody
        currency={data.currencyCode}
        lines={data.lines}
        amountMinor={data.amountMinor}
        allocatedMinor={data.allocatedMinor}
        creditMinor={data.creditMinor}
        invoiceHref={(invoiceId) => `${base}/invoices/${invoiceId}`}
      />
      <ReceiptPdfButton schoolId={school.id} receiptId={data.id} number={data.number} />
      {data.manualPaymentId ? (
        <Button asChild variant="outline" className="self-start">
          <Link href={`${base}/payments/${data.manualPaymentId}`}>{t("openPayment")}</Link>
        </Button>
      ) : null}
      <p className="text-xs break-all text-muted-foreground">{t("fingerprint", { value: data.contentSha256 })}</p>
    </div>
  );
}
