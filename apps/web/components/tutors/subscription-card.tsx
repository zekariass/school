"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Loader2Icon, ReceiptIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useMoney } from "@/components/fees/fees-ui";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { tk } from "@/lib/tutors/queries";
import {
  SUBSCRIPTION_GC_MS,
  actionsOf,
  billingPeriodOf,
  endOf,
  fetchSubscription,
  headlineOf,
  invoiceKind,
  issueInvoice,
  noteOf,
  promotionOf,
  sk,
  startTrial,
  stateOf,
  type ListingSubscription,
  type PlatformInvoice,
} from "@/lib/tutors/subscription";
import { PayInvoiceDialog } from "./pay-invoice-dialog";
import { InlineProblem, ToneBadge, useTutorMutation } from "./shared";
import { TermsGate } from "./terms-gate";
import { Notice } from "@/components/ui/notice";

/**
 * The tutor's listing subscription: what state it is in, in plain words, whether families can find the tutor now, the price of
 * the next period and the buttons the API allows (start the free trial, subscribe, pay the open invoice). Every number, date
 * and flag is the API's; this card does no price or date arithmetic. Paying buys a listing, never rank.
 */
export function SubscriptionCard({ listingStatus }: { listingStatus?: string }) {
  const t = useTranslations("tutors.subscription");
  const query = useQuery({ queryKey: sk.state, queryFn: fetchSubscription, gcTime: SUBSCRIPTION_GC_MS, retry: false });

  return (
    <Card data-testid="tutor-subscription">
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{query.data?.blocked === "LISTING_FREE" ? t("hintFree") : t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
        {!query.data && !query.isError ? <LoadingRows rows={3} /> : null}
        {query.data ? <SubscriptionBody subscription={query.data} listingStatus={listingStatus} /> : null}
      </CardContent>
    </Card>
  );
}

/** The card's content for one answer of the API (also what the render tests draw). */
export function SubscriptionBody({ subscription, listingStatus }: { subscription: ListingSubscription; listingStatus?: string }) {
  const t = useTranslations("tutors.subscription");
  const money = useMoney();
  const formatInstant = useFormatInstant();
  const client = useQueryClient();
  const state = stateOf(subscription);
  const headline = headlineOf(subscription, listingStatus);
  const extra = noteOf(subscription, listingStatus);
  const end = endOf(subscription);
  const price = subscription.price;
  const promotion = price ? promotionOf(price) : null;
  const period = price ? billingPeriodOf(price.billingPeriod) : null;
  const actions = actionsOf(subscription);
  // Each press that opens the confirmation is a dialog of its own (its Idempotency-Key is its own).
  const [paying, setPaying] = useState<{ invoice: PlatformInvoice; opened: number } | null>(null);
  const [opened, setOpened] = useState(0);

  const openPayment = (invoice: PlatformInvoice) => {
    setOpened((n) => n + 1);
    setPaying({ invoice, opened: opened + 1 });
  };

  const afterChange = async () => {
    await Promise.all([
      client.invalidateQueries({ queryKey: sk.state }),
      client.invalidateQueries({ queryKey: sk.invoices }),
      client.invalidateQueries({ queryKey: tk.preview }),
    ]);
  };
  const trial = useTutorMutation(
    () => startTrial(),
    async (next) => {
      client.setQueryData(sk.state, next);
      await afterChange();
    },
  );
  const subscribe = useTutorMutation(
    () => issueInvoice(),
    async (invoice) => {
      await afterChange();
      openPayment(invoice);
    },
  );
  const busy = trial.isPending || subscribe.isPending;
  const problem = trial.isError ? trial.error : subscribe.isError ? subscribe.error : null;

  return (
    <>
      <div className="flex flex-wrap items-center gap-3">
        <ToneBadge tone={state === "ACTIVE" || state === "TRIALING" ? "good" : state === "GRACE" ? "neutral" : state === "EXPIRED" ? "bad" : "neutral"} testId="tutor-subscription-state">
          {t(`state.${state}`)}
        </ToneBadge>
        <p className="text-sm font-medium" data-testid="tutor-subscription-visible">
          {subscription.visible ? t("visible.yes") : t("visible.no")}
        </p>
      </div>

      <p role="status" className="text-base" data-testid="tutor-subscription-headline" data-headline={headline}>
        {t(`headline.${headline}`, {
          date: end ? formatInstant(end) : "",
          days: subscription.trialDays ?? 0,
          graceDays: subscription.graceDays ?? 0,
        })}
      </p>
      {extra ? (
        <Notice tone="neutral" data-testid="tutor-subscription-extra" data-extra={extra} role="status">
          {t(`extra.${extra}`)}
        </Notice>
      ) : null}

      {price && typeof price.amountMinor === "number" ? (
        <section aria-label={t("price.label")} className="flex flex-col gap-1 rounded-lg border p-4" data-testid="tutor-subscription-price">
          <p className="text-sm text-muted-foreground">{t("price.label")}</p>
          <p className="font-heading text-title2 tabular-nums">
            {money(price.amountMinor, price.currencyCode)}
            {period ? (
              <>
                {" "}
                <span className="text-base font-medium text-muted-foreground">{t(`price.period.${period}`)}</span>
              </>
            ) : null}
          </p>
          {promotion ? (
            <p className="text-sm text-muted-foreground" data-testid="tutor-subscription-promotion">
              {t("price.promotion", {
                standard: money(promotion.standardMinor, price.currencyCode),
                date: price.promotionEndsAt ? formatInstant(price.promotionEndsAt) : "",
              })}
            </p>
          ) : null}
        </section>
      ) : null}

      {subscription.openInvoice && invoiceKind(subscription.openInvoice) === "open" ? <OpenInvoice invoice={subscription.openInvoice} /> : null}

      {problem ? <InlineProblem error={problem} fallback={t("actionFailed")} /> : null}

      <TermsGate>
        <div className="flex flex-wrap items-center gap-3">
          {actions.map((action) =>
            action.kind === "trial" ? (
              <Button key="trial" type="button" disabled={busy} onClick={() => trial.mutate()} data-testid="tutor-subscription-trial">
                {trial.isPending ? <Loader2Icon className="size-4 motion-safe:animate-spin" aria-hidden /> : null}
                {t("action.trial")}
              </Button>
            ) : action.kind === "pay" ? (
              <Button key="pay" type="button" variant={actions.length > 1 ? "outline" : "default"} disabled={busy} onClick={() => openPayment(action.invoice)} data-testid="tutor-subscription-pay">
                <WalletIcon className="size-4" aria-hidden />
                {t("action.pay")}
              </Button>
            ) : (
              <Button key="subscribe" type="button" variant={actions.length > 1 ? "outline" : "default"} disabled={busy} onClick={() => subscribe.mutate()} data-testid="tutor-subscription-subscribe">
                {subscribe.isPending ? <Loader2Icon className="size-4 motion-safe:animate-spin" aria-hidden /> : <WalletIcon className="size-4" aria-hidden />}
                {t(`action.subscribe.${state}`)}
              </Button>
            ),
          )}
          <Button asChild variant="ghost">
            <Link href="/tutor/invoices">
              <ReceiptIcon className="size-4" aria-hidden />
              {t("invoicesLink")}
            </Link>
          </Button>
        </div>
      </TermsGate>
      <p className="text-sm text-muted-foreground">{t("neverRank")}</p>
      {paying ? <PayInvoiceDialog key={paying.opened} invoice={paying.invoice} onClose={() => setPaying(null)} /> : null}
    </>
  );
}

/** The invoice that waits for payment, as the API describes it. */
function OpenInvoice({ invoice }: { invoice: PlatformInvoice }) {
  const t = useTranslations("tutors.subscription");
  const money = useMoney();
  const formatDate = useFormatDate();
  return (
    <section aria-label={t("open.label")} className="flex flex-col gap-1 rounded-lg border border-primary/40 bg-accent/40 p-4" data-testid="tutor-subscription-open">
      <p className="font-semibold">{t("open.title", { number: invoice.invoiceNo })}</p>
      <p className="text-sm">
        {t("open.line", {
          amount: money(invoice.amountMinor ?? 0, invoice.currencyCode),
          from: formatDate(invoice.periodStart),
          to: formatDate(invoice.periodEnd),
          due: formatDate(invoice.dueDate),
        })}
      </p>
    </section>
  );
}
