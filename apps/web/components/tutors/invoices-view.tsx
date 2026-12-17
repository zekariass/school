"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { ReceiptIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { useMoney } from "@/components/fees/fees-ui";
import { PageHeader } from "@/components/school/page-header";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { SUBSCRIPTION_GC_MS, fetchInvoices, invoiceKind, invoicePath, sk, type PlatformInvoice } from "@/lib/tutors/subscription";
import { InvoiceStatus } from "./invoice-parts";

/**
 * The tutor's invoices and receipts, newest first (a paid invoice is the receipt). The list is the API's keyset pages; amounts,
 * dates and codes are shown exactly as sent. It lives in memory for a few minutes and nowhere else.
 */
export function InvoicesView() {
  const t = useTranslations("tutors.subscription");
  const query = useInfiniteQuery({
    queryKey: sk.invoices,
    queryFn: ({ pageParam }) => fetchInvoices(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: SUBSCRIPTION_GC_MS,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className="flex flex-col gap-6" data-testid="tutor-invoices">
      <PageHeader
        icon={ReceiptIcon}
        title={t("invoices.title")}
        description={t("invoices.hint")}
        actions={
          <Button asChild variant="outline" className="min-h-11">
            <Link href="/tutor">{t("backToListing")}</Link>
          </Button>
        }
      />
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("invoices.loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={ReceiptIcon}>{t("invoices.empty")}</EmptyNotice> : null}
      {items.length > 0 ? (
        <ul className="flex flex-col gap-3">
          {items.map((invoice) => (
            <InvoiceRow key={invoice.id} invoice={invoice} />
          ))}
        </ul>
      ) : null}
      <LoadMore hasMore={Boolean(query.hasNextPage)} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

export function InvoiceRow({ invoice }: { invoice: PlatformInvoice }) {
  const t = useTranslations("tutors.subscription");
  const money = useMoney();
  const formatDate = useFormatDate();
  const kind = invoiceKind(invoice);
  return (
    <li>
      <Link
        href={invoicePath(invoice.id)}
        className="flex min-h-11 flex-wrap items-center justify-between gap-3 rounded-2xl border bg-card p-4 transition-colors hover:bg-accent/50 focus-visible:outline-2 focus-visible:outline-ring"
        data-testid="tutor-invoice-row"
      >
        <span className="flex min-w-0 flex-col gap-0.5">
          <span className="font-semibold">{t("invoices.number", { number: invoice.invoiceNo })}</span>
          <span className="text-sm text-muted-foreground">{t("invoices.period", { from: formatDate(invoice.periodStart), to: formatDate(invoice.periodEnd) })}</span>
        </span>
        <span className="flex flex-wrap items-center gap-3">
          {typeof invoice.amountMinor === "number" ? <span className="font-bold tabular-nums">{money(invoice.amountMinor, invoice.currencyCode)}</span> : null}
          <InvoiceStatus invoice={invoice} />
          <span className="sr-only">{kind === "paid" ? t("invoices.openReceipt") : t("invoices.openInvoice")}</span>
        </span>
      </Link>
    </li>
  );
}
