"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { LandmarkIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { PAYOUT_GC_MS, fetchPayoutAccounts, pyk, removePayoutAccount } from "@/lib/payouts/queries";
import { accountRejectReason, accountTone, knownAccountStatus } from "@/lib/payouts/rules";
import type { PayoutAccount } from "@/lib/payouts/types";
import { AccountDialog } from "./account-dialog";

/**
 * The tutor's payout accounts: the bank or wallet, the holder, the number **masked** (the API never sends it again), and what
 * the status means. A new account waits for platform finance to check it; only a verified one can receive a payout. Remove asks
 * first (the API refuses while a payout to the account is open and says so).
 */
export function AccountsCard() {
  const t = useTranslations("payouts.accounts");
  const problemText = useProblemText();
  const [adding, setAdding] = useState(false);
  const query = useQuery({ queryKey: pyk.accounts, queryFn: fetchPayoutAccounts, gcTime: PAYOUT_GC_MS, refetchOnWindowFocus: false, retry: false });
  const accounts = (query.data ?? []).filter((account) => !account.removed);
  const add = (
    <Button type="button" className="min-h-11" onClick={() => setAdding(true)} data-testid="add-account">
      <PlusIcon aria-hidden />
      {t("add")}
    </Button>
  );
  return (
    <Card data-testid="payout-accounts">
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {query.isPending ? <LoadingRows rows={2} /> : null}
        {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
        {query.isSuccess && accounts.length === 0 ? (
          <EmptyNotice icon={LandmarkIcon} action={add}>
            {t("empty")}
          </EmptyNotice>
        ) : null}
        {accounts.length > 0 ? (
          <>
            <ul className="flex flex-col divide-y">
              {accounts.map((account) => (
                <AccountRow key={account.id} account={account} />
              ))}
            </ul>
            <div>{add}</div>
          </>
        ) : null}
        {adding ? <AccountDialog onClose={() => setAdding(false)} /> : null}
      </CardContent>
    </Card>
  );
}

function AccountRow({ account }: { account: PayoutAccount }) {
  const t = useTranslations("payouts.accounts");
  const ts = useTranslations("payouts.accountStatus");
  const tr = useTranslations("payouts.accountReject");
  const problemText = useProblemText();
  const client = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const status = knownAccountStatus(account.status);
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => removePayoutAccount(account.id ?? ""),
    onSuccess: async () => {
      setConfirming(false);
      await client.invalidateQueries({ queryKey: pyk.accounts });
    },
  });
  return (
    <li className="flex flex-wrap items-start justify-between gap-3 py-3" data-testid="payout-account" data-status={status}>
      <div className="flex min-w-0 flex-col gap-1">
        <p className="font-medium">
          {account.methodName}
          <span className="ml-2 font-mono text-sm tabular-nums text-muted-foreground" data-testid="account-masked">
            {account.accountMasked}
          </span>
        </p>
        {account.holderName ? <p className="text-sm text-muted-foreground">{account.holderName}</p> : null}
        <p className="text-sm" data-testid="account-meaning">
          {ts(`${status}.meaning`)}
          {status === "REJECTED" ? ` ${tr(accountRejectReason(account.rejectReasonCode))}` : ""}
        </p>
      </div>
      <div className="flex items-center gap-2">
        <ToneBadge tone={accountTone(status) === "good" ? "good" : accountTone(status) === "bad" ? "bad" : "neutral"} testId="account-status">
          {ts(`${status}.label`)}
        </ToneBadge>
        <Button type="button" variant="outline" className="min-h-11" onClick={() => setConfirming(true)} data-testid="remove-account">
          <Trash2Icon aria-hidden />
          {t("remove")}
        </Button>
      </div>
      {confirming ? (
        <ConfirmDialog
          title={t("removeTitle")}
          description={t("removeBody", { method: account.methodName ?? "", last: account.accountMasked ?? "" })}
          confirmLabel={t("removeConfirm")}
          pending={remove.isPending}
          error={remove.isError ? problemText(remove.error, t("removeFailed")) : null}
          onConfirm={() => remove.mutate()}
          onClose={() => {
            remove.reset();
            setConfirming(false);
          }}
        />
      ) : null}
    </li>
  );
}
