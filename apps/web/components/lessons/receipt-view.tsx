"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, PrinterIcon, ReceiptIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { knownProvider } from "@/lib/payments/labels";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader } from "@/components/school/page-header";
import { ServiceKindLabel } from "@/components/tutoring/service-kind";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { hasProblemCode } from "@/lib/console/errors";
import { LESSONS_GC_MS, fetchReceipt, lk } from "@/lib/lessons/queries";
import { knownStatus, lessonHref, referenceOf, refundLineOf } from "@/lib/lessons/rules";
import type { Receipt } from "@/lib/lessons/types";
import { serviceKind } from "@/lib/tutoring/services";
import { showsTutorZone, zoneLabel } from "@/lib/tutoring/week";
import { useAmount, useWhen } from "./hooks";
import { Notice } from "@/components/ui/notice";

/**
 * The receipt of a paid lesson (`/tutoring/lessons/{bookingId}/receipt`): the booking reference and receipt number, the tutor's
 * public name, when (in the person's own zone, the tutor's too when it differs), how long, the amount, when it was paid and by
 * which provider, and what became of the lesson. It prints cleanly (the bar and the buttons are left out) and holds no child's
 * name and no contact. It is read once and kept only in memory for the usual three minutes. A lesson without a verified payment
 * of its own has no receipt (the API's 404 `tutoring.receipt_not_found`, shown as such); anybody else's booking is "nothing here".
 */
export function ReceiptView({ bookingId }: { bookingId: string }) {
  return <TutoringArea>{() => <ReceiptPage bookingId={bookingId} />}</TutoringArea>;
}

function ReceiptPage({ bookingId }: { bookingId: string }) {
  const t = useTranslations("lessons.receipt");
  const problemText = useProblemText();
  const query = useQuery({ queryKey: lk.receipt(bookingId), queryFn: () => fetchReceipt(bookingId), gcTime: LESSONS_GC_MS, staleTime: 0, refetchOnWindowFocus: false, retry: false });

  if (query.error instanceof ApiRequestError && query.error.status === 404) {
    if (hasProblemCode(query.error, "tutoring.receipt_not_found")) {
      return (
        <div className="mx-auto flex w-full max-w-2xl flex-col gap-4" data-testid="receipt-none">
          <BackLink bookingId={bookingId} />
          <Notice tone="neutral" role="status">
            {t("none")}
          </Notice>
        </div>
      );
    }
    return <NothingHere homeHref="/tutoring/lessons" />;
  }
  return (
    <div className="mx-auto flex w-full max-w-2xl flex-col gap-6" data-testid="lesson-receipt-page">
      <BackLink bookingId={bookingId} />
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.data ? <ReceiptBody receipt={query.data} /> : null}
    </div>
  );
}

function BackLink({ bookingId }: { bookingId: string }) {
  const t = useTranslations("lessons.receipt");
  return (
    <Button asChild variant="ghost" className="self-start print:hidden">
      <Link href={lessonHref(bookingId)}>
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
    </Button>
  );
}

/** The receipt as a page: facts in the order a receipt is read, a print button, nothing about the child. */
export function ReceiptBody({ receipt }: { receipt: Receipt }) {
  const t = useTranslations("lessons.receipt");
  const ts = useTranslations("lessons.status");
  const tr = useTranslations("lessons.refund");
  const tp = useTranslations("common.paymentProviders");
  const locale = useLocale();
  const when = useWhen();
  const amount = useAmount();
  const reference = referenceOf(receipt.bookingReference);
  const refund = refundLineOf(receipt.refund);
  const kind = serviceKind({ deliveryMode: "ONLINE", mediaFormat: receipt.mediaFormat === "AUDIO" ? "AUDIO" : "VIDEO", teachingType: "INDIVIDUAL" });
  const tutorZone = receipt.timeZone;

  const rows: { key: string; label: string; value: React.ReactNode }[] = [
    ...(receipt.number ? [{ key: "number", label: t("fields.number"), value: receipt.number }] : []),
    ...(reference ? [{ key: "reference", label: t("fields.reference"), value: <span data-testid="receipt-reference">{reference}</span> }] : []),
    { key: "service", label: t("fields.service"), value: <ServiceKindLabel kind={kind} /> },
    { key: "tutor", label: t("fields.tutor"), value: receipt.tutor?.displayName ?? "" },
    {
      key: "when",
      label: t("fields.when"),
      value: (
        <span>
          {when.range(receipt.startsAt, receipt.endsAt)}
          <span className="block text-xs font-normal text-muted-foreground">
            {t("yourZone", { zone: when.zoneName(receipt.startsAt) })}
            {showsTutorZone(when.zone, tutorZone, receipt.startsAt) && tutorZone ? ` ${t("tutorZone", { zone: zoneLabel(tutorZone, receipt.startsAt ?? new Date(), locale) })}` : ""}
          </span>
        </span>
      ),
    },
    { key: "length", label: t("fields.length"), value: t("minutes", { minutes: receipt.durationMinutes ?? 0 }) },
    { key: "amount", label: t("fields.amount"), value: <span className="font-heading text-heading tabular-nums">{amount(receipt.amountMinor, receipt.currencyCode)}</span> },
    ...(receipt.paidAt ? [{ key: "paid", label: t("fields.paid"), value: `${when.day(receipt.paidAt)}, ${when.clock(receipt.paidAt)}` }] : []),
    ...(receipt.providerCode ? [{ key: "provider", label: t("fields.provider"), value: tp(knownProvider(receipt.providerCode)) }] : []),
    ...(receipt.providerReference ? [{ key: "providerReference", label: t("fields.providerReference"), value: <span className="break-all">{receipt.providerReference}</span> }] : []),
    { key: "status", label: t("fields.status"), value: ts(knownStatus(receipt.bookingStatus)) },
    ...(refund ? [{ key: "refund", label: t("fields.refund"), value: tr(refund, { amount: amount(receipt.refund?.amountMinor, receipt.refund?.currencyCode) }) }] : []),
  ];

  return (
    <>
      <PageHeader icon={ReceiptIcon} title={reference ? t("titleWith", { reference }) : t("title")} description={t("hint")} />
      <Card className="print:border-0 print:shadow-none">
        <CardContent>
          <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-[minmax(9rem,13rem)_1fr]" data-testid="receipt-facts">
            {rows.map((row) => (
              <div key={row.key} className="contents" data-fact={row.key}>
                <dt className="text-sm text-muted-foreground">{row.label}</dt>
                <dd className="font-medium break-words">{row.value}</dd>
              </div>
            ))}
          </dl>
        </CardContent>
      </Card>
      <p className="text-sm text-muted-foreground">{t("note")}</p>
      <div className="flex flex-wrap items-center gap-3 print:hidden">
        <Button type="button" variant="outline" onClick={() => window.print()} data-testid="receipt-print">
          <PrinterIcon className="size-4" aria-hidden />
          {t("print")}
        </Button>
      </div>
    </>
  );
}
