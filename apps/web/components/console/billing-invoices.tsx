"use client";

import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ReceiptTextIcon, UndoIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { knownProvider } from "@/lib/payments/labels";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { ChipGroup } from "@/components/moderation/chips";
import { FormDialog } from "@/components/school/form-dialog";
import { ToneBadge } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogIcon, DialogTitle } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Link } from "@/i18n/navigation";
import {
  BILLING_GC_MS,
  INVOICE_STATUSES,
  VOID_REASONS,
  bk,
  canVoid,
  cleanFilters,
  currencyDigitsOf,
  digitsFor,
  fetchInvoice,
  fetchInvoices,
  invoiceStatusCode,
  invoiceTone,
  isReversal,
  parseTutorId,
  periodCode,
  voidReasonCode,
  voidInvoice,
  type CurrencyDigits,
  type InvoiceFilters,
  type PlatformInvoice,
  type VoidReason,
} from "@/lib/console/billing";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import { fetchCountries, queryKeys } from "@/lib/console/queries";
import { formatMoney } from "@/lib/fees/money";
import { shortId } from "@/lib/short-id";
import { useCan } from "./console-context";
import { FormField } from "./form-field";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "./states";

const ANY = "ANY";

/**
 * The platform's invoices (a tutor's listing today): newest first, filtered by status, country and tutor id. Money is shown exactly as
 * the API sends it (whole minor units with the currency's own decimals); a row carries ids, codes, dates and amounts, never a name.
 * Voiding an open invoice cancels it; voiding a paid one is a reversal and takes the period back (confirmed, with a reason code).
 * Lists are kept in memory for a minute after the screen is left; filters live in component state only (no address, no storage).
 */
export function InvoicesTab() {
  const t = useTranslations("console.billing");
  const canAudit = useCan(P.auditRead);
  const countries = useQuery({ queryKey: queryKeys.countries, queryFn: fetchCountries, staleTime: 600_000 });
  const [status, setStatus] = useState<string>("");
  const [country, setCountry] = useState<string>(ANY);
  const [tutorText, setTutorText] = useState("");
  const [tutorId, setTutorId] = useState<string | undefined>(undefined);
  const [tutorProblem, setTutorProblem] = useState(false);
  const [openId, setOpenId] = useState<string | null>(null);
  const locale = useLocale();

  const filters: InvoiceFilters = cleanFilters({
    status: INVOICE_STATUSES.find((s) => s === status),
    countryCode: country === ANY ? undefined : country,
    subscriberId: tutorId,
  });
  const query = useInfiniteQuery({
    queryKey: bk.invoices(filters),
    queryFn: ({ pageParam }) => fetchInvoices(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: BILLING_GC_MS,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  const digits = currencyDigitsOf(countries.data ?? []);

  function applyTutor() {
    const trimmed = tutorText.trim();
    if (trimmed === "") {
      setTutorProblem(false);
      setTutorId(undefined);
      return;
    }
    const parsed = parseTutorId(trimmed);
    setTutorProblem(parsed === null);
    if (parsed) setTutorId(parsed);
  }

  return (
    <div className="flex flex-col gap-4">
      <form
        className="flex flex-col gap-4 rounded-2xl border bg-card p-3"
        noValidate
        onSubmit={(event) => {
          event.preventDefault();
          applyTutor();
        }}
      >
        <ChipGroup
          label={t("invoices.status")}
          testId="billing-filter-status"
          value={status}
          options={[{ value: "", label: t("invoices.any") }, ...INVOICE_STATUSES.map((value) => ({ value: value as string, label: t(`invoiceStatus.${value}`) }))]}
          onChange={setStatus}
        />
        <div className="flex flex-wrap items-end gap-4">
          <FormField label={t("invoices.country")} className="min-w-56">
            {(props) => (
              <Select value={country} onValueChange={setCountry}>
                <SelectTrigger {...props} className="w-full">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value={ANY}>{t("invoices.anyCountry")}</SelectItem>
                  {(countries.data ?? []).map((c) => (
                    <SelectItem key={c.code} value={c.code}>
                      {c.nameI18n[locale] ?? c.nameI18n.en ?? c.code}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            )}
          </FormField>
          <FormField label={t("invoices.tutorId")} hint={t("invoices.tutorIdHint")} error={tutorProblem ? t("invoices.tutorIdInvalid") : null} className="min-w-72 flex-1">
            {(props) => <Input {...props} autoComplete="off" spellCheck={false} value={tutorText} onChange={(e) => setTutorText(e.target.value)} onBlur={applyTutor} />}
          </FormField>
          <Button type="submit" variant="outline" className="min-h-11">
            {t("invoices.apply")}
          </Button>
        </div>
      </form>

      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={ReceiptTextIcon}>{t("invoices.empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-2" data-testid="billing-invoices">
        {items.map((invoice) => (
          <InvoiceRow key={invoice.id} invoice={invoice} digits={digits} onOpen={() => setOpenId(invoice.id)} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      {canAudit ? (
        <Link href="/platform/audit-log?action=billing." className="inline-flex min-h-11 w-fit items-center gap-2 text-sm font-semibold text-primary underline-offset-4 hover:underline">
          {t("invoices.auditLink")}
        </Link>
      ) : null}
      {openId ? <InvoiceDialog invoiceId={openId} digits={digits} onClose={() => setOpenId(null)} /> : null}
    </div>
  );
}

function money(invoice: Pick<PlatformInvoice, "amountMinor" | "currencyCode">, digits: CurrencyDigits, locale: string, amount = invoice.amountMinor ?? 0) {
  return formatMoney(amount, invoice.currencyCode, locale, digitsFor(digits, invoice.currencyCode));
}

export function InvoiceRow({ invoice, digits, onOpen }: { invoice: PlatformInvoice; digits: CurrencyDigits; onOpen: () => void }) {
  const t = useTranslations("console.billing");
  const locale = useLocale();
  const formatDate = useFormatDate();
  return (
    <li data-testid="billing-invoice" data-status={invoice.status}>
      <button type="button" onClick={onOpen} className="flex min-h-11 w-full flex-wrap items-center gap-3 rounded-2xl border bg-card p-3 text-start hover:bg-accent/40">
        <div className="min-w-0 flex-1">
          <p className="flex flex-wrap items-center gap-2">
            <span className="font-semibold">{invoice.invoiceNo}</span>
            <ToneBadge tone={invoiceTone(invoice.status)}>{t(`invoiceStatus.${invoiceStatusCode(invoice.status)}`)}</ToneBadge>
          </p>
          <p className="text-sm text-muted-foreground">
            {t("invoices.rowMeta", { plan: invoice.planCode, country: invoice.countryCode, period: formatDate(invoice.periodStart) + " – " + formatDate(invoice.periodEnd) })}
            {invoice.subscriberId ? ` · ${t("invoices.tutorShort", { id: shortId(invoice.subscriberId) })}` : ""}
          </p>
        </div>
        <div className="text-end">
          <p className="text-lg font-extrabold" data-testid="billing-invoice-amount">
            {money(invoice, digits, locale)}
          </p>
          <p className="text-sm text-muted-foreground">{t("invoices.due", { date: formatDate(invoice.dueDate) })}</p>
        </div>
      </button>
    </li>
  );
}

/** One invoice in full, read from the API when it is opened, with the void action. */
function InvoiceDialog({ invoiceId, digits, onClose }: { invoiceId: string; digits: CurrencyDigits; onClose: () => void }) {
  const t = useTranslations("console.billing");
  const tp = useTranslations("common.paymentProviders");
  const locale = useLocale();
  const formatInstant = useFormatInstant();
  const formatDate = useFormatDate();
  const [voiding, setVoiding] = useState(false);
  const query = useQuery({ queryKey: bk.invoice(invoiceId), queryFn: () => fetchInvoice(invoiceId), gcTime: 0, retry: false });
  const invoice = query.data;

  return (
    <>
      <Dialog open={!voiding} onOpenChange={(open) => !open && onClose()}>
        <DialogContent className="max-h-[90dvh] overflow-y-auto" data-testid="billing-invoice-dialog">
          <div className="mb-1 flex items-start gap-3">
            <DialogIcon icon={ReceiptTextIcon} tone="brand" />
            <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
              <DialogTitle>{invoice ? invoice.invoiceNo : t("invoices.detailTitle")}</DialogTitle>
              <DialogDescription>{t("invoices.detailDescription")}</DialogDescription>
            </DialogHeader>
          </div>
          {query.isPending ? <LoadingRows rows={3} /> : null}
          {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
          {invoice ? (
            <>
              <dl className="grid grid-cols-[max-content_1fr] gap-x-4 gap-y-2 text-sm" data-testid="billing-invoice-detail">
                <Field label={t("detail.status")}>
                  <ToneBadge tone={invoiceTone(invoice.status)}>{t(`invoiceStatus.${invoiceStatusCode(invoice.status)}`)}</ToneBadge>
                </Field>
                <Field label={t("detail.amount")}>
                  <span className="font-extrabold" data-testid="billing-detail-amount">
                    {money(invoice, digits, locale)}
                  </span>
                </Field>
                {invoice.standardAmountMinor !== undefined && invoice.standardAmountMinor !== invoice.amountMinor ? (
                  <Field label={t("detail.listAmount")}>{money(invoice, digits, locale, invoice.standardAmountMinor)}</Field>
                ) : null}
                {invoice.promotional ? <Field label={t("detail.promotional")}>{t("yes")}</Field> : null}
                <Field label={t("detail.plan")}>
                  {invoice.planCode} · {t(`period.${periodCode(invoice.billingPeriod)}`)}
                </Field>
                <Field label={t("detail.country")}>{invoice.countryCode}</Field>
                <Field label={t("detail.tutor")}>{invoice.subscriberId ? <span className="font-mono">{invoice.subscriberId}</span> : t("detail.tutorErased")}</Field>
                <Field label={t("detail.period")}>
                  {formatDate(invoice.periodStart)} – {formatDate(invoice.periodEnd)}
                </Field>
                <Field label={t("detail.issued")}>{formatInstant(invoice.issuedAt)}</Field>
                <Field label={t("detail.due")}>{formatDate(invoice.dueDate)}</Field>
                {invoice.paidAt ? <Field label={t("detail.paid")}>{formatInstant(invoice.paidAt)}</Field> : null}
                {invoice.providerCode ? <Field label={t("detail.provider")}>{tp(knownProvider(invoice.providerCode))}</Field> : null}
                {invoice.voidedAt ? <Field label={t("detail.voided")}>{formatInstant(invoice.voidedAt)}</Field> : null}
                {invoice.voidReasonCode ? (
                  <Field label={t("detail.voidReason")}>{voidReasonCode(invoice.voidReasonCode) ? t(`voidReason.${voidReasonCode(invoice.voidReasonCode)!}`) : invoice.voidReasonCode}</Field>
                ) : null}
              </dl>
              {canVoid(invoice) ? (
                <div className="flex justify-end">
                  <Button variant="destructive" className="min-h-11" onClick={() => setVoiding(true)}>
                    <UndoIcon className="size-4" aria-hidden />
                    {isReversal(invoice) ? t("void.reverseButton") : t("void.button")}
                  </Button>
                </div>
              ) : null}
            </>
          ) : null}
        </DialogContent>
      </Dialog>
      {voiding && invoice ? <VoidDialog invoice={invoice} amount={money(invoice, digits, locale)} onClose={() => setVoiding(false)} onDone={() => setVoiding(false)} /> : null}
    </>
  );
}

function Field({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <>
      <dt className="text-muted-foreground">{label}</dt>
      <dd className="min-w-0 break-words">{children}</dd>
    </>
  );
}

/**
 * The confirmation of a void: what it does (cancel, or reverse a paid one: the money goes back outside the system and the tutor
 * loses the period it bought), and a reason code the person must choose. No free text.
 */
export function VoidDialog({ invoice, amount, onClose, onDone }: { invoice: PlatformInvoice; amount: string; onClose: () => void; onDone: () => void }) {
  const t = useTranslations("console.billing");
  const queryClient = useQueryClient();
  const [reason, setReason] = useState<VoidReason | "">("");
  const [missing, setMissing] = useState(false);
  const reversal = isReversal(invoice);
  const run = useMutation({
    gcTime: 0,
    mutationFn: async (code: VoidReason) => voidInvoice(invoice.id, code),
    onSuccess: async () => {
      await Promise.all([queryClient.invalidateQueries({ queryKey: bk.invoicesAll }), queryClient.invalidateQueries({ queryKey: bk.invoice(invoice.id) })]);
      onDone();
    },
  });
  return (
    <FormDialog
      icon={UndoIcon}
      title={reversal ? t("void.reverseTitle") : t("void.title")}
      description={reversal ? t("void.reverseDescription", { number: invoice.invoiceNo, amount }) : t("void.description", { number: invoice.invoiceNo, amount })}
      submitLabel={reversal ? t("void.reverseSubmit") : t("void.submit")}
      pending={run.isPending}
      error={run.isError ? errorMessage(run.error, t("saveFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setMissing(reason === "");
        if (reason !== "") run.mutate(reason);
      }}
    >
      <FormField label={t("void.reason")} error={missing ? t("void.reasonRequired") : null}>
        {(props) => (
          <Select value={reason} onValueChange={(v) => setReason(v as VoidReason)}>
            <SelectTrigger {...props} className="w-full" data-testid="billing-void-reason">
              <SelectValue placeholder={t("void.reasonChoose")} />
            </SelectTrigger>
            <SelectContent>
              {VOID_REASONS.map((code) => (
                <SelectItem key={code} value={code}>
                  {t(`voidReason.${code}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </FormField>
      {reversal ? <p className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">{t("void.reverseWarning")}</p> : null}
    </FormDialog>
  );
}
