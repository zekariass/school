"use client";

import { useInfiniteQuery, useQuery, useQueryClient } from "@tanstack/react-query";
import { BadgePercentIcon, CreditCardIcon, ReceiptTextIcon, SparklesIcon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { Money, useMoney } from "@/components/fees/fees-ui";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { InlineProblem, ToneBadge, useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { errorMessage } from "@/lib/console/errors";
import {
  blockOf,
  canChoose,
  canTry,
  endOf,
  fetchBilling,
  fetchInvoice,
  fetchInvoices,
  fetchQuotes,
  invoiceKind,
  isBillingOff,
  issueInvoice,
  modeOf,
  percentOf,
  rangeOf,
  SCHOOL_BILLING_GC_MS,
  sbk,
  startTrial,
  stateOf,
  type BillingView,
  type PlanQuote,
  type PlatformInvoice,
} from "@/lib/school-billing/billing";
import { SP } from "@/lib/school/access";
import { PayPlanInvoiceDialog } from "./pay-plan-invoice-dialog";

/**
 * The school's plan with the platform (M31, `/s/{slug}/billing`): the plan it has and until when, the students it is counted for,
 * what a year of each plan costs it (list price, the discount of its size, its own discount), the free trial, the open invoice with
 * the payment, and the invoices (a paid one is the receipt). For holders of `school.plan.manage`; while school billing is off for
 * the school the API answers 403 `school_billing.disabled` and the page says it is not available. Everything shown is the API's.
 */
export function SchoolBillingView() {
  return (
    <RequirePermission anyOf={[SP.planManage]}>
      <BillingBody />
    </RequirePermission>
  );
}

function BillingBody() {
  const t = useTranslations("schoolBilling");
  const { school } = useSchool();
  const view = useQuery({ queryKey: sbk.view(school.id), queryFn: () => fetchBilling(school.id), gcTime: SCHOOL_BILLING_GC_MS, retry: false });
  if (view.isPending) return <LoadingRows rows={4} />;
  if (view.isError) {
    if (isBillingOff(view.error)) {
      return (
        <div className={pageContainerClass("wide")} data-testid="school-billing-off">
          <EmptyNotice icon={CreditCardIcon}>{t("off")}</EmptyNotice>
        </div>
      );
    }
    return <ErrorNotice message={errorMessage(view.error, t("loadFailed"))} onRetry={() => void view.refetch()} />;
  }
  return (
    <div className={pageContainerClass("wide")} data-testid="school-billing-page">
      <PageHeader icon={CreditCardIcon} title={t("title")} description={t("subtitle")} />
      <CurrentPlan view={view.data} />
      <PlanChoices view={view.data} />
      <InvoiceList />
    </div>
  );
}

const STATE_TONE = { NONE: "neutral", MANUAL: "good", TRIALING: "good", ACTIVE: "good", GRACE: "bad", EXPIRED: "bad" } as const;

function CurrentPlan({ view }: { view: BillingView }) {
  const t = useTranslations("schoolBilling");
  const formatInstant = useFormatInstant(view.timeZone);
  const formatDate = useFormatDate();
  const state = stateOf(view);
  const end = endOf(view);
  const block = blockOf(view);
  const [paying, setPaying] = useState<PlatformInvoice | null>(null);
  const open = view.openInvoice && invoiceKind(view.openInvoice) === "open" ? view.openInvoice : null;
  return (
    <section aria-labelledby="school-billing-current" className="mt-6 flex flex-col gap-4">
      <h2 id="school-billing-current" className="text-lg font-extrabold">
        {t("current.title")}
      </h2>
      <Card className="shadow-sm">
        <CardContent className="flex flex-col gap-3 px-4 py-4" data-testid="school-billing-current">
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-xl font-extrabold">{view.planName ?? t("current.freePlan")}</span>
            <ToneBadge tone={STATE_TONE[state]} testId="school-billing-state">
              {t(`state.${state}`)}
            </ToneBadge>
          </div>
          <p className="text-muted-foreground">{end ? t(`headline.${state}`, { date: formatInstant(end) }) : t(`headline.${state}`, { date: "" })}</p>
          {block ? <p className="text-sm text-muted-foreground">{t(`blocked.${block}`)}</p> : null}
        </CardContent>
      </Card>
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
        <StatTile icon={UsersIcon} tone="sky" value={view.studentCount ?? 0} label={t("current.students")} testId="school-billing-students" />
        {view.discount ? (
          <StatTile
            icon={BadgePercentIcon}
            tone="meadow"
            value={t("current.discountValue", { percent: percentOf(view.discount.percentBasisPoints ?? 0) })}
            label={view.discount.endsOn ? t("current.discountUntil", { date: formatDate(view.discount.endsOn) }) : t("current.discount")}
          />
        ) : null}
        {state === "NONE" && view.trialAvailable ? (
          <StatTile icon={SparklesIcon} tone="grape" value={t("current.trialDays", { days: view.trialDays ?? 0 })} label={t("current.trialOffered")} />
        ) : null}
      </div>
      <p className="text-sm text-muted-foreground">{t("current.countRule", { graceDays: view.graceDays ?? 0 })}</p>
      {open ? (
        <Card className="border-primary/40 shadow-sm" data-testid="school-billing-open-invoice">
          <CardContent className="flex flex-wrap items-center justify-between gap-3 px-4 py-4">
            <div className="flex flex-col">
              <span className="font-semibold">{t("open.title", { number: open.invoiceNo })}</span>
              <span className="text-sm text-muted-foreground">{t("open.due", { date: formatDate(open.dueDate) })}</span>
            </div>
            <div className="flex items-center gap-3">
              <Money minor={open.amountMinor ?? 0} currency={open.currencyCode} className="text-xl font-extrabold" />
              <Button className="min-h-11" onClick={() => setPaying(open)} data-testid="school-billing-pay">
                {t("open.pay")}
              </Button>
            </div>
          </CardContent>
        </Card>
      ) : null}
      {paying ? <PayPlanInvoiceDialog invoice={paying} onClose={() => setPaying(null)} /> : null}
    </section>
  );
}

function PlanChoices({ view }: { view: BillingView }) {
  const t = useTranslations("schoolBilling");
  const { school } = useSchool();
  const quotes = useQuery({ queryKey: sbk.quotes(school.id), queryFn: () => fetchQuotes(school.id), gcTime: SCHOOL_BILLING_GC_MS, retry: false });
  return (
    <section aria-labelledby="school-billing-plans" className="mt-8 flex flex-col gap-4">
      <h2 id="school-billing-plans" className="text-lg font-extrabold">
        {t("plans.title")}
      </h2>
      <p className="text-sm text-muted-foreground">{t("plans.intro")}</p>
      {quotes.isPending ? <LoadingRows rows={2} /> : null}
      {quotes.isError ? <ErrorNotice message={errorMessage(quotes.error, t("loadFailed"))} onRetry={() => void quotes.refetch()} /> : null}
      {quotes.isSuccess && quotes.data.plans.length === 0 ? <EmptyNotice icon={CreditCardIcon}>{t("plans.empty")}</EmptyNotice> : null}
      {quotes.isSuccess ? (
        <ul className="grid gap-4 lg:grid-cols-2" data-testid="school-billing-quotes">
          {quotes.data.plans.map((quote) => (
            <QuoteCard key={quote.planCode} quote={quote} view={view} />
          ))}
        </ul>
      ) : null}
    </section>
  );
}

function QuoteCard({ quote, view }: { quote: PlanQuote; view: BillingView }) {
  const t = useTranslations("schoolBilling");
  const money = useMoney();
  const { school } = useSchool();
  const client = useQueryClient();
  const problemText = useProblemText();
  const [details, setDetails] = useState(false);
  const [confirmTrial, setConfirmTrial] = useState(false);
  const [paying, setPaying] = useState<PlatformInvoice | null>(null);
  const mode = modeOf(quote.pricingMode);
  const refresh = () => client.invalidateQueries({ queryKey: sbk.root(school.id) });
  const issue = useTutorMutation((_: void, key) => issueInvoice(school.id, quote.planCode, key), async (invoice) => {
    await refresh();
    setPaying(invoice);
  });
  const trial = useTutorMutation<void, Awaited<ReturnType<typeof startTrial>>>(() => startTrial(school.id, quote.planCode), async () => {
    setConfirmTrial(false);
    await refresh();
  });
  const currency = quote.currencyCode;
  return (
    <li>
      <Card className="h-full shadow-sm" data-testid="school-billing-quote">
        <CardContent className="flex h-full flex-col gap-3 px-4 py-4">
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="text-lg font-extrabold">{quote.planName}</h3>
            {quote.current ? <ToneBadge tone="good">{t("plans.current")}</ToneBadge> : null}
            {mode ? <ToneBadge tone="neutral">{t(`mode.${mode}`)}</ToneBadge> : null}
          </div>
          <p className="text-3xl font-extrabold tabular-nums" data-testid="school-billing-amount">
            {money(quote.amountMinor ?? 0, currency)}
            <span className="ml-1 text-base font-semibold text-muted-foreground">{t("plans.perYear")}</span>
          </p>
          <dl className="grid grid-cols-[1fr_auto] gap-x-4 gap-y-1 text-sm">
            <dt className="text-muted-foreground">{t("plans.list", { students: quote.studentCount ?? 0 })}</dt>
            <dd className="text-right tabular-nums">{money(quote.listAmountMinor ?? 0, currency)}</dd>
            {(quote.sizeDiscountMinor ?? 0) > 0 ? (
              <>
                <dt className="text-muted-foreground">{t("plans.sizeDiscount")}</dt>
                <dd className="text-right tabular-nums">−{money(quote.sizeDiscountMinor ?? 0, currency)}</dd>
              </>
            ) : null}
            {(quote.schoolDiscountMinor ?? 0) > 0 ? (
              <>
                <dt className="text-muted-foreground">{t("plans.schoolDiscount", { percent: percentOf(quote.schoolDiscountBasisPoints ?? 0) })}</dt>
                <dd className="text-right tabular-nums">−{money(quote.schoolDiscountMinor ?? 0, currency)}</dd>
              </>
            ) : null}
          </dl>
          {quote.fits === false ? <p className="text-sm font-semibold text-destructive">{t("plans.tooSmall", { max: quote.maxStudents ?? 0 })}</p> : null}
          {details ? (
            <table className="w-full text-sm" data-testid="school-billing-lines">
              <caption className="sr-only">{t("plans.linesCaption", { plan: quote.planName })}</caption>
              <thead>
                <tr className="text-left text-muted-foreground">
                  <th scope="col" className="font-semibold">{t("plans.lineRange")}</th>
                  <th scope="col" className="text-right font-semibold">{t("plans.lineStudents")}</th>
                  <th scope="col" className="text-right font-semibold">{t("plans.lineDiscount")}</th>
                  <th scope="col" className="text-right font-semibold">{t("plans.lineAmount")}</th>
                </tr>
              </thead>
              <tbody>
                {quote.lines.map((line) => (
                  <tr key={line.minStudents ?? 0}>
                    <td>{rangeOf(line)}</td>
                    <td className="text-right tabular-nums">{line.students}</td>
                    <td className="text-right tabular-nums">{(line.discountBasisPoints ?? 0) > 0 ? `${percentOf(line.discountBasisPoints ?? 0)}%` : "–"}</td>
                    <td className="text-right tabular-nums">{money((line.subtotalMinor ?? 0) - (line.discountMinor ?? 0), currency)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          ) : null}
          <div className="mt-auto flex flex-wrap gap-2 pt-2">
            {canChoose(quote, view) ? (
              <Button className="min-h-11" disabled={issue.isPending} onClick={() => issue.mutate()} data-testid="school-billing-choose">
                {quote.current ? t("plans.renew") : t("plans.choose")}
              </Button>
            ) : null}
            {canTry(quote, view) ? (
              <Button variant="outline" className="min-h-11" onClick={() => setConfirmTrial(true)} data-testid="school-billing-try">
                {t("plans.try", { days: view.trialDays ?? 0 })}
              </Button>
            ) : null}
            <Button variant="ghost" className="min-h-11" aria-expanded={details} onClick={() => setDetails((d) => !d)}>
              {details ? t("plans.hideDetails") : t("plans.showDetails")}
            </Button>
          </div>
          {issue.isError ? <InlineProblem error={issue.error} fallback={t("plans.issueFailed")} /> : null}
        </CardContent>
      </Card>
      {confirmTrial ? (
        <ConfirmDialog
          destructive={false}
          title={t("trial.title", { plan: quote.planName })}
          description={t("trial.body", { days: view.trialDays ?? 0 })}
          confirmLabel={t("trial.start")}
          pending={trial.isPending}
          error={trial.isError ? problemText(trial.error, t("trial.failed")) : null}
          onConfirm={() => trial.mutate()}
          onClose={() => setConfirmTrial(false)}
        />
      ) : null}
      {paying ? <PayPlanInvoiceDialog invoice={paying} onClose={() => setPaying(null)} /> : null}
    </li>
  );
}

function InvoiceList() {
  const t = useTranslations("schoolBilling");
  const { school } = useSchool();
  const formatDate = useFormatDate();
  const [openId, setOpenId] = useState<string | null>(null);
  const list = useInfiniteQuery({
    queryKey: sbk.invoices(school.id),
    queryFn: ({ pageParam }) => fetchInvoices(school.id, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor ?? undefined,
    gcTime: SCHOOL_BILLING_GC_MS,
    retry: false,
  });
  const invoices = list.data?.pages.flatMap((p) => p.items) ?? [];
  return (
    <section aria-labelledby="school-billing-invoices" className="mt-8 flex flex-col gap-4">
      <h2 id="school-billing-invoices" className="text-lg font-extrabold">
        {t("invoices.title")}
      </h2>
      {list.isPending ? <LoadingRows rows={2} /> : null}
      {list.isError ? <ErrorNotice message={errorMessage(list.error, t("loadFailed"))} onRetry={() => void list.refetch()} /> : null}
      {list.isSuccess && invoices.length === 0 ? <EmptyNotice icon={ReceiptTextIcon}>{t("invoices.empty")}</EmptyNotice> : null}
      {invoices.length > 0 ? (
        <ul className="flex flex-col gap-2" data-testid="school-billing-invoice-list">
          {invoices.map((invoice) => {
            const kind = invoiceKind(invoice);
            return (
              <li key={invoice.id}>
                <button
                  type="button"
                  className="flex min-h-11 w-full flex-wrap items-center justify-between gap-2 rounded-2xl border bg-card px-4 py-3 text-left hover:bg-accent"
                  onClick={() => setOpenId(invoice.id)}
                >
                  <span className="flex flex-col">
                    <span className="font-semibold">{invoice.invoiceNo}</span>
                    <span className="text-sm text-muted-foreground">
                      {t("invoices.period", { from: formatDate(invoice.periodStart), to: formatDate(invoice.periodEnd) })}
                    </span>
                  </span>
                  <span className="flex items-center gap-2">
                    <ToneBadge tone={kind === "paid" ? "good" : kind === "open" ? "bad" : "neutral"}>{t(`invoices.kind.${kind}`)}</ToneBadge>
                    <Money minor={invoice.amountMinor ?? 0} currency={invoice.currencyCode} className="font-semibold" />
                  </span>
                </button>
              </li>
            );
          })}
        </ul>
      ) : null}
      <LoadMore hasMore={list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => void list.fetchNextPage()} />
      {openId ? <InvoiceDialog invoiceId={openId} onClose={() => setOpenId(null)} /> : null}
    </section>
  );
}

/** One invoice; a paid one is the receipt (number, period, students counted, amounts, paid date, provider). Read when opened, not kept. */
function InvoiceDialog({ invoiceId, onClose }: { invoiceId: string; onClose: () => void }) {
  const t = useTranslations("schoolBilling");
  const { school } = useSchool();
  const formatDate = useFormatDate();
  const formatInstant = useFormatInstant(school.timezone);
  const money = useMoney();
  const invoice = useQuery({ queryKey: sbk.invoice(school.id, invoiceId), queryFn: () => fetchInvoice(school.id, invoiceId), gcTime: 0, retry: false });
  const data = invoice.data;
  return (
    <Dialog open onOpenChange={(open) => (open ? null : onClose())}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{data ? (invoiceKind(data) === "paid" ? t("receipt.title") : t("receipt.invoiceTitle")) : t("receipt.invoiceTitle")}</DialogTitle>
          <DialogDescription>{data ? data.invoiceNo : ""}</DialogDescription>
        </DialogHeader>
        {invoice.isPending ? <LoadingRows rows={3} /> : null}
        {invoice.isError ? <ErrorNotice message={errorMessage(invoice.error, t("loadFailed"))} /> : null}
        {data ? (
          <dl className="grid grid-cols-[1fr_auto] gap-x-4 gap-y-2 text-sm" data-testid="school-billing-receipt">
            <dt className="text-muted-foreground">{t("receipt.plan")}</dt>
            <dd className="text-right">{data.planCode}</dd>
            <dt className="text-muted-foreground">{t("receipt.period")}</dt>
            <dd className="text-right">{t("invoices.period", { from: formatDate(data.periodStart), to: formatDate(data.periodEnd) })}</dd>
            {typeof data.studentCount === "number" ? (
              <>
                <dt className="text-muted-foreground">{t("receipt.students")}</dt>
                <dd className="text-right tabular-nums">{data.studentCount}</dd>
              </>
            ) : null}
            <dt className="text-muted-foreground">{t("receipt.list")}</dt>
            <dd className="text-right tabular-nums">{money(data.standardAmountMinor ?? 0, data.currencyCode)}</dd>
            {(data.sizeDiscountMinor ?? 0) > 0 ? (
              <>
                <dt className="text-muted-foreground">{t("plans.sizeDiscount")}</dt>
                <dd className="text-right tabular-nums">−{money(data.sizeDiscountMinor ?? 0, data.currencyCode)}</dd>
              </>
            ) : null}
            {(data.schoolDiscountMinor ?? 0) > 0 ? (
              <>
                <dt className="text-muted-foreground">{t("plans.schoolDiscount", { percent: percentOf(data.schoolDiscountBasisPoints ?? 0) })}</dt>
                <dd className="text-right tabular-nums">−{money(data.schoolDiscountMinor ?? 0, data.currencyCode)}</dd>
              </>
            ) : null}
            <dt className="font-semibold">{t("receipt.total")}</dt>
            <dd className="text-right font-extrabold tabular-nums">{money(data.amountMinor ?? 0, data.currencyCode)}</dd>
            <dt className="text-muted-foreground">{t("receipt.status")}</dt>
            <dd className="text-right">{t(`invoices.kind.${invoiceKind(data)}`)}</dd>
            {data.paidAt ? (
              <>
                <dt className="text-muted-foreground">{t("receipt.paidAt")}</dt>
                <dd className="text-right">{formatInstant(data.paidAt)}</dd>
              </>
            ) : (
              <>
                <dt className="text-muted-foreground">{t("receipt.due")}</dt>
                <dd className="text-right">{formatDate(data.dueDate)}</dd>
              </>
            )}
            {data.providerCode ? (
              <>
                <dt className="text-muted-foreground">{t("receipt.provider")}</dt>
                <dd className="text-right">{data.providerCode}</dd>
              </>
            ) : null}
          </dl>
        ) : null}
        <div className="flex justify-end">
          <Button variant="outline" className="min-h-11" onClick={onClose}>
            {t("receipt.close")}
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  );
}
