"use client";

import { useInfiniteQuery, useQuery, type UseInfiniteQueryResult } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import { useCallback } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { errorMessage, hasProblemCode } from "@/lib/console/errors";
import { canReadFees, canSeeFeeReports } from "@/lib/fees/access";
import { fetchReportsAvailable } from "@/lib/fees/reports";
import { formatMoney } from "@/lib/fees/money";
import { FEES_GC_MS, fetchFeesAvailable, fk, type CashSessionStatus, type CreditStatus, type InvoiceStatus, type ManualPaymentStatus, type ReceiptStatus } from "@/lib/fees/queries";
import { invoiceTone, type Tone } from "@/lib/fees/view";
import { cn } from "@/lib/utils";
import type { LucideIcon } from "lucide-react";

/** The amount formatter of the viewer's language: the currency always comes with the amount (from the API). */
export function useMoney(): (minor: number, currency: string) => string {
  const locale = useLocale();
  return useCallback((minor, currency) => formatMoney(minor, currency, locale), [locale]);
}

/** An amount of money, in the number style of the viewer. */
export function Money({ minor, currency, className }: { minor: number; currency: string; className?: string }) {
  const money = useMoney();
  return <span className={cn("tabular-nums", className)}>{money(minor, currency)}</span>;
}

const TONE_VARIANT = { neutral: "secondary", good: "success", warn: "warning", bad: "destructive" } as const;

/** A soft status badge with a dot of its tone (the new look's status tags); the colour never carries the meaning alone (the word is always there). */
export function ToneBadge({ tone, variant, children }: { tone: Tone; variant?: "info"; children: React.ReactNode }) {
  return <Badge variant={variant ?? TONE_VARIANT[tone]}>{children}</Badge>;
}

export function InvoiceStatusBadge({ status }: { status: InvoiceStatus }) {
  const tStatus = useTranslations("school.fees.invoiceStatus");
  // An invoice that is issued or partly paid is "open" (blue); only the tone of an overdue one warns, and nothing unpaid is red.
  return (
    <ToneBadge tone={invoiceTone(status)} variant={status === "ISSUED" || status === "PARTIALLY_PAID" ? "info" : undefined}>
      {tStatus(status)}
    </ToneBadge>
  );
}

/**
 * Whether the school has fees on (and the viewer may look): the menu and the section use the same answer. Somebody who only
 * has the reports (a campus administrator) asks the reports.
 */
export function useFeesAvailable(options: { enabled?: boolean } = {}) {
  const { school, permissions } = useSchool();
  const reads = canReadFees(permissions);
  return useQuery({
    queryKey: fk.availability(school.id),
    queryFn: () => (reads ? fetchFeesAvailable(school.id) : fetchReportsAvailable(school.id)),
    enabled: (options.enabled ?? true) && (reads || canSeeFeeReports(permissions)),
    staleTime: 5 * 60_000,
    gcTime: FEES_GC_MS,
    retry: false,
  });
}

type Page = { items: readonly unknown[]; nextCursor?: string | null };

/** A keyset-paged fee list: all the pages loaded so far as one array. Kept in memory for a short time only. */
export function useFeeList<P extends Page>(queryKey: readonly unknown[], fetchPage: (cursor: string | undefined) => Promise<P>, options: { refetchInterval?: number | false } = {}) {
  const query = useInfiniteQuery({
    queryKey,
    queryFn: ({ pageParam }) => fetchPage(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor ?? undefined,
    gcTime: FEES_GC_MS,
    ...(options.refetchInterval !== undefined ? { refetchInterval: options.refetchInterval } : {}),
  });
  const rows = (query.data?.pages.flatMap((page) => page.items) ?? []) as P["items"][number][];
  return { query, rows };
}

/** Loading, error, empty and "Load more" around the rows of a paged list. */
export function ListBody<T>({
  list,
  loadFailed,
  empty,
  emptyIcon,
  emptyAction,
  children,
}: {
  list: { query: UseInfiniteQueryResult<unknown>; rows: T[] };
  loadFailed: string;
  empty: string;
  emptyIcon?: LucideIcon;
  emptyAction?: React.ReactNode;
  children: (rows: T[]) => React.ReactNode;
}) {
  const { query, rows } = list;
  if (query.isPending) return <LoadingRows rows={4} />;
  if (query.isError) return <ErrorNotice message={errorMessage(query.error, loadFailed)} onRetry={() => void query.refetch()} />;
  if (rows.length === 0) {
    return (
      <EmptyNotice icon={emptyIcon} action={emptyAction}>
        {empty}
      </EmptyNotice>
    );
  }
  return (
    <>
      {children(rows)}
      <LoadMore hasMore={query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </>
  );
}

/**
 * The API's sentence for a failed fee action, as one string for a dialog's inline error. A refusal for the two-person rule
 * gets one more sentence saying what to do; the first sentence is the API's own (the rule is never derived on the client).
 */
export function useProblemMessage(): (error: unknown, fallback: string) => string {
  const t = useTranslations("school.fees");
  return useCallback(
    (error, fallback) => {
      const sentence = errorMessage(error, fallback);
      return hasProblemCode(error, "fee.second_person_required") ? `${sentence} ${t("secondPersonHelp")}` : sentence;
    },
    [t],
  );
}

/** A recorded payment's state in words; waiting is the only one that is tinted as "do something". */
export function PaymentStatusBadge({ status }: { status: ManualPaymentStatus }) {
  const tState = useTranslations("school.fees.paymentStatus");
  return <ToneBadge tone={status === "VERIFIED" ? "good" : status === "PENDING" ? "warn" : "neutral"}>{tState(status)}</ToneBadge>;
}

export function ReceiptStatusBadge({ status }: { status: ReceiptStatus }) {
  const tReceipt = useTranslations("school.fees.receiptStatus");
  return <ToneBadge tone={status === "ISSUED" ? "good" : "warn"}>{tReceipt(status)}</ToneBadge>;
}

/** A cash session's state in words; a count that waits, or was sent back, is tinted as "do something". */
export function CashStatusBadge({ status }: { status: CashSessionStatus }) {
  const tCash = useTranslations("school.fees.cashStatus");
  return <ToneBadge tone={status === "SIGNED_OFF" ? "good" : status === "OPEN" ? "neutral" : "warn"}>{tCash(status)}</ToneBadge>;
}

/** A use or a return of credit in words; waiting is tinted as "do something". */
export function CreditStatusBadge({ status }: { status: CreditStatus }) {
  const tCredit = useTranslations("school.fees.creditStatus");
  return <ToneBadge tone={status === "APPLIED" || status === "VERIFIED" ? "good" : status === "PENDING" ? "warn" : "neutral"}>{tCredit(status)}</ToneBadge>;
}
