"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, ReceiptTextIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { FEES_GC_MS, fetchFamilyReceipt, fetchFamilyReceipts, fk, type GuardianReceipt } from "@/lib/fees/queries";
import { ListBody, Money, ReceiptStatusBadge, useFeeList } from "./fees-ui";
import { ReceiptBody } from "./receipt-body";
import { ReceiptPdfButton } from "./receipt-pdf-button";

const BACK = "inline-flex min-h-11 items-center gap-2 self-start font-semibold text-brand underline-offset-4 hover:underline";

/** The receipts of the guardian's children, newest first: only what `GET /me/fees/receipts` returns. */
export function FamilyReceipts() {
  const t = useTranslations("family.fees.receiptList");
  const tm = useTranslations("school.fees.methods");
  const formatInstant = useFormatInstant();
  const list = useFeeList(fk.familyReceipts(), (cursor) => fetchFamilyReceipts(undefined, cursor));

  return (
    <section aria-labelledby="family-receipts-title" className="flex flex-col gap-4" data-testid="family-receipts">
      <Link href="/family/fees" className={BACK}>
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <header className="flex flex-col gap-1">
        <h1 id="family-receipts-title" className="text-3xl font-bold">
          {t("title")}
        </h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={ReceiptTextIcon}>
        {(rows: GuardianReceipt[]) => (
          <ul className="flex flex-col gap-2">
            {rows.map((receipt) => (
              <li key={receipt.id}>
                <Link href={`/family/fees/receipts/${receipt.id}`} className="block rounded-2xl outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background">
                  <Card className="shadow-none transition-colors hover:bg-muted/50">
                    <CardContent className="flex flex-wrap items-center justify-between gap-3">
                      <div className="min-w-0">
                        <p className="font-semibold">
                          {receipt.studentName} <span className="font-normal text-muted-foreground">· {receipt.number}</span>
                        </p>
                        <p className="text-sm text-muted-foreground">
                          {receipt.schoolName} · {formatInstant(receipt.issuedAt)} · {tm(receipt.method)}
                        </p>
                      </div>
                      <div className="flex items-center gap-3">
                        <Money minor={receipt.amountMinor} currency={receipt.currencyCode} className="font-bold" />
                        <ReceiptStatusBadge status={receipt.status} />
                      </div>
                    </CardContent>
                  </Card>
                </Link>
              </li>
            ))}
          </ul>
        )}
      </ListBody>
    </section>
  );
}

/** One receipt of a child. A voided one says so, never why or by whom (the API sends neither). */
export function FamilyReceipt({ receiptId }: { receiptId: string }) {
  const t = useTranslations("family.fees.receiptList");
  const tr = useTranslations("school.fees.receipt");
  const tm = useTranslations("school.fees.methods");
  const formatInstant = useFormatInstant();
  const receipt = useQuery({ queryKey: fk.familyReceipt(receiptId), queryFn: () => fetchFamilyReceipt(receiptId), gcTime: FEES_GC_MS });

  if (receipt.isPending) return <LoadingRows rows={5} />;
  if (receipt.isError) return <ErrorNotice message={errorMessage(receipt.error, t("receiptFailed"))} onRetry={() => void receipt.refetch()} />;
  const data = receipt.data;

  return (
    <section aria-labelledby="family-receipt-title" className="flex flex-col gap-6" data-testid="family-receipt">
      <Link href="/family/fees/receipts" className={BACK}>
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("backToReceipts")}
      </Link>
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h1 id="family-receipt-title" className="text-2xl font-bold">
            {tr("title", { number: data.number })}
          </h1>
          <p className="text-muted-foreground">
            {data.studentName} · {data.schoolName}
          </p>
          <p className="text-sm text-muted-foreground">
            {tr("issued", { date: formatInstant(data.issuedAt) })} · {tm(data.method)}
          </p>
        </div>
        <ReceiptStatusBadge status={data.status} />
      </header>
      {data.status === "VOIDED" ? (
        <p className="rounded-2xl bg-destructive/10 p-4 text-sm font-medium text-destructive">
          {data.voidedAt ? tr("voided", { date: formatInstant(data.voidedAt) }) : tr("voidedNoDate")} {t("voidedHelp")}
        </p>
      ) : null}
      <ReceiptBody
        currency={data.currencyCode}
        lines={data.lines}
        amountMinor={data.amountMinor}
        allocatedMinor={data.allocatedMinor}
        creditMinor={data.creditMinor}
        invoiceHref={(invoiceId) => `/family/fees/invoices/${invoiceId}`}
      />
      <ReceiptPdfButton receiptId={data.id} number={data.number} />
    </section>
  );
}
