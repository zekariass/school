"use client";

import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { CircleCheckIcon, CircleDashedIcon, CircleIcon, CircleXIcon, ReceiptTextIcon, Undo2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { useAmount, useWhen } from "@/components/lessons/hooks";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { PAYOUT_GC_MS, fetchPayouts, pyk, withdrawPayout } from "@/lib/payouts/queries";
import { canWithdraw, knownPayoutStatus, payoutFailReason, payoutRejectReason, payoutTone, summaryOf, timelineOf, type Step } from "@/lib/payouts/rules";
import type { Payout } from "@/lib/payouts/types";
import { closeWithdraw, withdrawOptions } from "@/lib/payouts/withdraw";

/** The cursor-paged list of the tutor's payout requests, newest first (the API's own, nobody else's). */
export function usePayoutRequests() {
  return useInfiniteQuery({
    queryKey: pyk.requests,
    queryFn: ({ pageParam }) => fetchPayouts(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: PAYOUT_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
}

/**
 * My payout requests: each with its state in plain words, a short timeline (asked, approved by platform finance, paid, or where it
 * stopped and why, with a reason from the closed lists of the API), the transfer reference once it is paid, and **Withdraw** while
 * the request is still only requested. The API decides again (409 once finance has taken it in) and its words are shown.
 */
export function RequestsCard({ query }: { query: ReturnType<typeof usePayoutRequests> }) {
  const t = useTranslations("payouts.requests");
  const problemText = useProblemText();
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <Card data-testid="payout-requests">
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {query.isPending ? <LoadingRows rows={2} /> : null}
        {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
        {query.isSuccess && items.length === 0 ? <EmptyNotice icon={ReceiptTextIcon}>{t("empty")}</EmptyNotice> : null}
        <ul className="flex flex-col divide-y">
          {items.map((payout) => (
            <PayoutRow key={payout.id} payout={payout} />
          ))}
        </ul>
        <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      </CardContent>
    </Card>
  );
}

function PayoutRow({ payout }: { payout: Payout }) {
  const t = useTranslations("payouts.requests");
  const ts = useTranslations("payouts.status");
  const summary = useTranslations("payouts.summary");
  const reject = useTranslations("payouts.rejectReason");
  const fail = useTranslations("payouts.failReason");
  const amount = useAmount();
  const when = useWhen();
  const status = knownPayoutStatus(payout.status);
  // After a withdrawal, or a refusal, the row loses its Withdraw button: focus goes to the row, not to the top of the page.
  const rowRef = useRef<HTMLLIElement>(null);
  const reason = status === "REJECTED" ? reject(payoutRejectReason(payout.rejectReasonCode)) : status === "FAILED" ? fail(payoutFailReason(payout.failReasonCode)) : null;
  return (
    <li ref={rowRef} tabIndex={-1} className="flex flex-col gap-3 py-4 outline-none" data-testid="payout-row" data-status={status}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div>
          <p className="text-lg font-bold tabular-nums" data-testid="payout-amount">
            {amount(payout.amountMinor, payout.currencyCode)}
          </p>
          <p className="text-sm text-muted-foreground">
            {t("to", { method: payout.methodName ?? "", last: payout.accountMasked ?? "" })}
            {payout.requestedAt ? ` · ${t("asked", { when: `${when.day(payout.requestedAt)}, ${when.clock(payout.requestedAt)}` })}` : ""}
          </p>
        </div>
        <ToneBadge tone={payoutTone(status)} testId="payout-status">
          {ts(status)}
        </ToneBadge>
      </div>
      <p className="text-sm" data-testid="payout-summary">
        {summary(summaryOf(payout))}
      </p>
      {reason ? (
        <p className="text-sm font-medium" data-testid="payout-reason">
          {reason}
        </p>
      ) : null}
      {status === "PAID" && payout.transferReference ? (
        <p className="text-sm text-muted-foreground" data-testid="payout-reference">
          {t("reference", { reference: payout.transferReference })}
        </p>
      ) : null}
      <Timeline steps={timelineOf(payout)} />
      {canWithdraw(payout) ? <Withdraw payout={payout} onSettled={() => rowRef.current?.focus()} /> : null}
    </li>
  );
}

function Timeline({ steps }: { steps: Step[] }) {
  const t = useTranslations("payouts.timeline");
  const when = useWhen();
  return (
    <ol className="flex flex-col gap-1.5" aria-label={t("label")} data-testid="payout-timeline">
      {steps.map((step) => {
        const Icon = step.state === "done" ? CircleCheckIcon : step.state === "stopped" ? CircleXIcon : step.state === "current" ? CircleDashedIcon : CircleIcon;
        return (
          <li key={step.key} className="flex items-center gap-2 text-sm" data-step={step.key} data-state={step.state}>
            <Icon className={step.state === "stopped" ? "size-4 text-destructive" : step.state === "done" ? "size-4 text-primary" : "size-4 text-muted-foreground"} aria-hidden />
            <span className={step.state === "todo" ? "text-muted-foreground" : "font-medium"}>{t(step.key)}</span>
            {step.at ? <span className="text-muted-foreground">{`${when.day(step.at)}, ${when.clock(step.at)}`}</span> : null}
            <span className="sr-only">{t(`state.${step.state}`)}</span>
          </li>
        );
      })}
    </ol>
  );
}

function Withdraw({ payout, onSettled }: { payout: Payout; onSettled: () => void }) {
  const t = useTranslations("payouts.withdraw");
  const problemText = useProblemText();
  const amount = useAmount();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const refresh = () => Promise.all([client.invalidateQueries({ queryKey: pyk.requests }), client.invalidateQueries({ queryKey: pyk.terms })]);
  // the row may lose its Withdraw button once the list is read again: let the page settle, then keep focus on the row
  const reload = async () => {
    await refresh();
    window.setTimeout(onSettled, 0);
  };
  const withdraw = useMutation(withdrawOptions(() => withdrawPayout(payout.id ?? ""), { close: () => setOpen(false), refresh: reload }));
  return (
    <>
      <Button type="button" variant="outline" className="min-h-11 self-start" onClick={() => setOpen(true)} data-testid="withdraw-payout">
        <Undo2Icon aria-hidden />
        {t("button")}
      </Button>
      {open ? (
        <ConfirmDialog
          title={t("title")}
          description={t("body", { amount: amount(payout.amountMinor, payout.currencyCode) })}
          confirmLabel={t("confirm")}
          destructive={false}
          pending={withdraw.isPending}
          error={withdraw.isError ? problemText(withdraw.error, t("failed")) : null}
          onConfirm={() => withdraw.mutate()}
          onClose={() => void closeWithdraw({ failed: withdraw.isError, reset: withdraw.reset, close: () => setOpen(false), refresh: reload })}
        />
      ) : null}
    </>
  );
}
