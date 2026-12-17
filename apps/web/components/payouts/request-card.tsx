"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { BanknoteArrowUpIcon, InfoIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { FormField } from "@/components/console/form-field";
import { useAmount } from "@/components/lessons/hooks";
import { ToneBadge, useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { PAYOUT_GC_MS, fetchPayoutAccounts, fetchPayoutTerms, pyk, requestPayout } from "@/lib/payouts/queries";
import { parseAmount, requestState, termsOf, verifiedAccounts } from "@/lib/payouts/rules";
import type { Payout, PayoutCreate } from "@/lib/payouts/types";

/**
 * Asks for a payout: an amount in the currency of the tutor's country (the only one payouts are made in), between the minimum
 * and what is available (both from `GET .../payout-terms`), to a verified account. It is offered only when it can work (no open
 * request, a verified account, enough money); the API checks everything again under its lock and its refusals are shown in its
 * own words, after which the figures are read again. The request carries an `Idempotency-Key` that is kept only while the same
 * request is retried after a lost answer.
 */
export function RequestCard({ open }: { open: Payout | undefined }) {
  const t = useTranslations("payouts.request");
  const problemText = useProblemText();
  const amountText = useAmount();
  const client = useQueryClient();
  const terms = useQuery({ queryKey: pyk.terms, queryFn: fetchPayoutTerms, select: termsOf, gcTime: PAYOUT_GC_MS, refetchOnWindowFocus: false, retry: false });
  const accounts = useQuery({ queryKey: pyk.accounts, queryFn: fetchPayoutAccounts, gcTime: PAYOUT_GC_MS, refetchOnWindowFocus: false, retry: false });
  const [accountId, setAccountId] = useState("");
  const [amount, setAmount] = useState("");
  const [submitted, setSubmitted] = useState(false);
  const [done, setDone] = useState(false);
  const refresh = () => Promise.all([client.invalidateQueries({ queryKey: pyk.terms }), client.invalidateQueries({ queryKey: pyk.requests }), client.invalidateQueries({ queryKey: ["lessons", "tutor", "wallet"] })]);
  const ask = useTutorMutation(
    (body: PayoutCreate, key) => requestPayout(body, key),
    async () => {
      setAmount("");
      setSubmitted(false);
      setDone(true);
      await refresh();
    },
  );

  const data = terms.data;
  const list = verifiedAccounts(accounts.data ?? []);
  const chosen = list.find((account) => account.id === accountId) ?? (list.length === 1 ? list[0] : undefined);
  const chosenId = chosen?.id;
  const parsed = data ? parseAmount(amount, data) : undefined;
  const problem = submitted && parsed && "problem" in parsed ? parsed.problem : null;
  const state = data && accounts.data ? requestState({ terms: data, accounts: accounts.data, open }) : undefined;

  return (
    <Card data-testid="payout-request">
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {terms.isPending || accounts.isPending ? <LoadingRows rows={2} /> : null}
        {terms.isError ? <ErrorNotice message={problemText(terms.error, t("loadFailed"))} onRetry={() => void terms.refetch()} /> : null}
        {data && state && state !== "ready" ? (
          <p role="note" className="flex items-start gap-2 rounded-2xl bg-muted p-3 text-sm" data-testid="payout-request-blocked" data-state={state}>
            <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
            {t(`blocked.${state}`, { minimum: amountText(data.minimumMinor, data.currencyCode), available: amountText(data.availableMinor, data.currencyCode) })}
          </p>
        ) : null}
        {data && state === "ready" ? (
          <form
            noValidate
            className="flex flex-col gap-4"
            onSubmit={(event) => {
              event.preventDefault();
              setSubmitted(true);
              setDone(false);
              const result = parseAmount(amount, data);
              if (!chosenId || !("minor" in result)) return;
              ask.mutate({ accountId: chosenId, amountMinor: result.minor, currencyCode: data.currencyCode }, { onError: () => void refresh() });
            }}
          >
            <dl className="grid gap-3 sm:grid-cols-3">
              <Fact label={t("currency")} value={data.currencyCode} testId="request-currency" />
              <Fact label={t("minimum")} value={amountText(data.minimumMinor, data.currencyCode)} testId="request-minimum" />
              <Fact label={t("available")} value={amountText(data.availableMinor, data.currencyCode)} testId="request-available" />
            </dl>
            <FormField label={t("account")} error={submitted && !chosen ? t("problem.accountRequired") : null}>
              {(props) => (
                <Select value={chosen?.id ?? ""} onValueChange={setAccountId}>
                  <SelectTrigger {...props} className="w-full" data-testid="request-account">
                    <SelectValue placeholder={t("accountChoose")} />
                  </SelectTrigger>
                  <SelectContent>
                    {list.map((account) => (
                      <SelectItem key={account.id} value={account.id ?? ""}>
                        {`${account.methodName ?? ""} ${account.accountMasked ?? ""}`}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              )}
            </FormField>
            <FormField
              label={t("amount", { currency: data.currencyCode })}
              hint={t("amountHint", { minimum: amountText(data.minimumMinor, data.currencyCode), available: amountText(data.availableMinor, data.currencyCode) })}
              error={problem ? t(`problem.amount.${problem}`, { minimum: amountText(data.minimumMinor, data.currencyCode), available: amountText(data.availableMinor, data.currencyCode) }) : null}
            >
              {(props) => (
                <Input
                  {...props}
                  inputMode="decimal"
                  autoComplete="off"
                  value={amount}
                  onChange={(event) => {
                    setAmount(event.target.value);
                    setDone(false);
                  }}
                  data-testid="request-amount"
                />
              )}
            </FormField>
            {ask.isError ? (
              <p role="alert" className="text-sm font-medium text-destructive" data-testid="request-problem">
                {problemText(ask.error, t("failed"))}
              </p>
            ) : null}
            {done ? (
              <p role="status" className="text-sm font-medium" data-testid="request-done">
                {t("done")}
              </p>
            ) : null}
            <Button type="submit" className="min-h-11 self-start" disabled={ask.isPending} data-testid="request-send">
              <BanknoteArrowUpIcon aria-hidden />
              {ask.isPending ? t("sending") : t("submit")}
            </Button>
          </form>
        ) : null}
        {open ? (
          <p className="flex items-center gap-2 text-sm" data-testid="payout-request-open">
            <ToneBadge tone="neutral">{t("openChip")}</ToneBadge>
            {amountText(open.amountMinor, open.currencyCode)}
          </p>
        ) : null}
      </CardContent>
    </Card>
  );
}

function Fact({ label, value, testId }: { label: string; value: string; testId: string }) {
  return (
    <div className="rounded-2xl border bg-card p-3" data-testid={testId}>
      <dt className="text-sm text-muted-foreground">{label}</dt>
      <dd className="text-lg font-bold tabular-nums">{value}</dd>
    </div>
  );
}
