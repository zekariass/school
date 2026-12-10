"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { InfoIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { useProblemText } from "@/components/tutors/shared";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { LESSONS_GC_MS, fetchWallet, fetchWalletEntries, lk } from "@/lib/lessons/queries";
import { entrySign, walletIsEmpty } from "@/lib/lessons/rules";
import { WALLET_ENTRY_TYPES, type WalletBalance, type WalletEntry } from "@/lib/lessons/types";
import { useAmount, useWhen } from "./hooks";

/**
 * The tutor's wallet: per currency the pending earnings (inside the dispute window), the available balance, the commission
 * the platform kept and the payouts so far (all summed from the ledger by the API), and the ledger itself, newest first, keyset
 * paged. Payouts arrive with a later release, and this tab says so; nothing here can be withdrawn yet.
 */
export function TutorWalletTab() {
  const t = useTranslations("lessons.wallet");
  const problemText = useProblemText();
  const wallet = useQuery({ queryKey: lk.wallet, queryFn: fetchWallet, gcTime: LESSONS_GC_MS, refetchOnWindowFocus: false, retry: false });
  const balances = wallet.data?.balances ?? [];

  return (
    <div className="flex flex-col gap-6" data-testid="tutor-wallet">
      <Card>
        <CardHeader>
          <CardTitle>{t("title")}</CardTitle>
          <CardDescription>{t("hint")}</CardDescription>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <p role="note" className="flex items-start gap-2 rounded-2xl bg-muted p-3 text-sm" data-testid="payouts-later">
            <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
            {t("payoutsLater")}
          </p>
          {wallet.isPending ? <LoadingRows rows={2} /> : null}
          {wallet.isError ? <ErrorNotice message={problemText(wallet.error, t("loadFailed"))} onRetry={() => void wallet.refetch()} /> : null}
          {wallet.data && walletIsEmpty(wallet.data.balances) ? <EmptyNotice icon={WalletIcon}>{t("empty")}</EmptyNotice> : null}
          {balances.map((balance) => (
            <BalanceBlock key={balance.currencyCode} balance={balance} />
          ))}
        </CardContent>
      </Card>
      <Ledger />
    </div>
  );
}

function BalanceBlock({ balance }: { balance: WalletBalance }) {
  const t = useTranslations("lessons.wallet");
  const amount = useAmount();
  const tiles = [
    { key: "pending", minor: balance.pendingMinor, hint: t("pendingHint") },
    { key: "available", minor: balance.availableMinor, hint: t("availableHint") },
    { key: "commission", minor: balance.commissionTotalMinor, hint: t("commissionHint") },
    { key: "payouts", minor: balance.payoutsTotalMinor, hint: t("payoutsHint") },
  ] as const;
  return (
    <section aria-label={balance.currencyCode} className="flex flex-col gap-2" data-testid="wallet-balance" data-currency={balance.currencyCode}>
      <h3 className="text-sm font-semibold text-muted-foreground">{balance.currencyCode}</h3>
      <dl className="grid gap-3 sm:grid-cols-2">
        {tiles.map((tile) => (
          <div key={tile.key} className="rounded-2xl border bg-card p-4" data-testid={`wallet-${tile.key}`}>
            <dt className="text-sm text-muted-foreground">{t(tile.key)}</dt>
            <dd className="text-xl font-bold tabular-nums">{amount(tile.minor ?? 0, balance.currencyCode)}</dd>
            <dd className="text-xs text-muted-foreground">{tile.hint}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}

function Ledger() {
  const t = useTranslations("lessons.wallet");
  const problemText = useProblemText();
  const query = useInfiniteQuery({
    queryKey: lk.walletEntries,
    queryFn: ({ pageParam }) => fetchWalletEntries(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: LESSONS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const entries = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("history")}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {query.isPending ? <LoadingRows rows={3} /> : null}
        {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
        {query.isSuccess && entries.length === 0 ? <EmptyNotice icon={WalletIcon}>{t("historyEmpty")}</EmptyNotice> : null}
        <ul className="flex flex-col divide-y" data-testid="wallet-entries">
          {entries.map((entry) => (
            <EntryRow key={entry.id} entry={entry} />
          ))}
        </ul>
        <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      </CardContent>
    </Card>
  );
}

/** One ledger entry: what it is, when, and its amount with the sign of what it does to the tutor's money. */
export function EntryRow({ entry }: { entry: WalletEntry }) {
  const t = useTranslations("lessons.wallet.entry");
  const amount = useAmount();
  const when = useWhen();
  const type = WALLET_ENTRY_TYPES.find((known) => known === entry.entryType);
  const sign = entrySign(entry.entryType);
  return (
    <li className="flex flex-wrap items-center justify-between gap-2 py-3" data-testid="wallet-entry" data-type={entry.entryType}>
      <div>
        <p className="font-medium">{type ? t(type) : t("other")}</p>
        {entry.createdAt ? <p className="text-sm text-muted-foreground">{`${when.day(entry.createdAt)}, ${when.clock(entry.createdAt)}`}</p> : null}
      </div>
      <p className="font-semibold tabular-nums">
        {sign}
        {amount(Math.abs(entry.amountMinor ?? 0), entry.currencyCode)}
      </p>
    </li>
  );
}
