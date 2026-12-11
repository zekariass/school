"use client";

import { useInfiniteQuery, useMutation, useQuery } from "@tanstack/react-query";
import { BanIcon, CalendarPlusIcon, ChevronRightIcon, FileSearchIcon, RotateCcwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { useAmount } from "@/components/lessons/hooks";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { ChipGroup } from "@/components/moderation/chips";
import { FormDialog } from "@/components/school/form-dialog";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { Link } from "@/i18n/navigation";
import { invoiceStatusCode, type PlatformInvoice } from "@/lib/console/billing";
import {
  LISTING_ACTIONS,
  LISTING_ACTION_REASONS,
  MARKETPLACE_GC_MS,
  RUN_STATUSES,
  VISIBILITIES,
  extendRun,
  fetchListingHistory,
  fetchListingRuns,
  mk,
  reinstateRun,
  suspendRun,
  type ListingActionEntry,
  type ListingActionReason,
  type ListingRun,
  type RunFilters,
  type RunStatus,
} from "@/lib/console/marketplace";
import { ACTION_NOTE_MAX, EXTEND_MAX_DAYS, EXTEND_MIN_DAYS, noteFits, parseExtendDays, runActions } from "@/lib/console/marketplace-access";
import { P } from "@/lib/console/permissions";
import { shortId } from "@/lib/short-id";
import { knownOr, type Tone } from "@/lib/tutors/view";
import { useCan } from "./console-context";
import { FormField } from "./form-field";
import { CountrySelect, Fact, MarketplaceFrame, TutorIdFilter, useRefreshMarketplace } from "./marketplace-parts";
import { ProblemNotice } from "./problem-notice";
import { EmptyNotice, LoadMore, LoadingRows } from "./states";

/** A tutor's verification states that have words (`tutors.status.verification`); anything else shows its code. */
const VERIFICATION_STATUSES = ["UNVERIFIED", "PENDING_REVIEW", "VERIFIED", "REJECTED", "SUSPENDED"] as const;

/** The colour of a run's status: the meaning is always in the words too. */
function runTone(status: string | undefined): Tone {
  if (status === "ACTIVE" || status === "TRIALING") return "good";
  if (status === "SUSPENDED" || status === "EXPIRED" || status === "PAST_DUE") return "bad";
  return "neutral";
}

export function RunStatusBadge({ status }: { status: string | undefined }) {
  const t = useTranslations("console.marketplace.subscriptions.status");
  const known = knownOr<RunStatus | "">(status, RUN_STATUSES, "");
  return (
    <ToneBadge tone={runTone(status)} testId="run-status">
      {known ? t(known) : (status ?? "")}
    </ToneBadge>
  );
}

function VisibilityLine({ visibility }: { visibility: string | undefined }) {
  const t = useTranslations("console.marketplace.subscriptions");
  const known = knownOr<(typeof VISIBILITIES)[number] | "">(visibility, VISIBILITIES, "");
  if (!visibility) return null;
  return <span data-testid="run-visibility">{t("visibilityLine", { visibility: known ? t(`visibility.${known}`) : visibility })}</span>;
}

/**
 * `/platform/marketplace/subscriptions`: each tutor's latest listing run, by status, country and tutor id (newest first, keyset
 * paged). A row carries ids, codes and dates, never a name. Operations (`platform.tutoring.manage`) may extend a live run by whole
 * days, suspend it or reinstate a suspended one, each with a reason code and an optional note; finance reads. Renewal is manual: the
 * tutor pays an invoice, nothing renews by itself.
 */
export function MarketplaceSubscriptionsView() {
  const t = useTranslations("console.marketplace");
  const ts = useTranslations("console.marketplace.subscriptions.status");
  const [status, setStatus] = useState<string>("");
  const [country, setCountry] = useState("");
  const [tutorId, setTutorId] = useState("");
  const filters: RunFilters = {
    ...(status ? { status: status as RunStatus } : {}),
    ...(country ? { countryCode: country } : {}),
    ...(tutorId ? { tutorId } : {}),
  };
  const query = useInfiniteQuery({
    queryKey: mk.runs(filters),
    queryFn: ({ pageParam }) => fetchListingRuns(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: MARKETPLACE_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <MarketplaceFrame page="subscriptions" title={t("subscriptions.title")} description={t("subscriptions.subtitle")}>
      <div className="flex flex-col gap-4 rounded-2xl border bg-card p-3">
        <ChipGroup<string>
          label={t("filters.status")}
          testId="run-filter-status"
          value={status}
          options={[{ value: "", label: t("filters.any") }, ...RUN_STATUSES.map((value) => ({ value: value as string, label: ts(value) }))]}
          onChange={setStatus}
        />
        <div className="flex flex-wrap items-start gap-4">
          <CountrySelect value={country} onChange={setCountry} label={t("filters.country")} anyLabel={t("filters.anyCountry")} />
          <div className="min-w-72 flex-1">
            <TutorIdFilter onApply={setTutorId} />
          </div>
        </div>
      </div>
      <p className="text-sm text-muted-foreground" data-testid="renewal-manual">
        {t("subscriptions.manualRenewal")}
      </p>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={FileSearchIcon}>{t("subscriptions.empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-3" data-testid="listing-runs">
        {items.map((run) => (
          <RunRow key={run.subscriptionId} run={run} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </MarketplaceFrame>
  );
}

/** One run: the tutor's id, the country and plan, the status and directory visibility, the dates, and the acts its status allows. */
export function RunRow({ run, linkToHistory = true }: { run: ListingRun; linkToHistory?: boolean }) {
  const t = useTranslations("console.marketplace.subscriptions");
  const canManage = useCan(P.tutoringManage);
  const formatInstant = useFormatInstant();
  const tv = useTranslations("tutors.status.verification");
  const [dialog, setDialog] = useState<"extend" | "suspend" | "reinstate" | null>(null);
  const acts = runActions(run.status, canManage);
  const verification = knownOr<(typeof VERIFICATION_STATUSES)[number] | "">(run.verificationStatus, VERIFICATION_STATUSES, "");
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="listing-run" data-status={run.status}>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="font-semibold">
            {t("tutor", { id: shortId(run.tutorId ?? "") })} · {run.countryCode} · {run.planCode}
          </p>
          <p className="text-sm text-muted-foreground">
            <VisibilityLine visibility={run.visibility} />
          </p>
        </div>
        <RunStatusBadge status={run.status} />
      </div>
      <dl className="grid gap-1 sm:grid-cols-2">
        {run.trialEndsAt ? <Fact label={t("trialEnds")}>{formatInstant(run.trialEndsAt)}</Fact> : null}
        {run.periodEnd ? <Fact label={t("periodEnd")}>{formatInstant(run.periodEnd)}</Fact> : null}
        {run.graceEndsAt ? <Fact label={t("graceEnds")}>{formatInstant(run.graceEndsAt)}</Fact> : null}
        {run.verificationStatus ? <Fact label={t("verification")}>{verification ? tv(verification) : run.verificationStatus}</Fact> : null}
      </dl>
      <div className="flex flex-wrap gap-2">
        {acts.extend ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog("extend")} data-testid="run-extend">
            <CalendarPlusIcon aria-hidden />
            {t("actions.extend")}
          </Button>
        ) : null}
        {acts.suspend ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog("suspend")} data-testid="run-suspend">
            <BanIcon aria-hidden />
            {t("actions.suspend")}
          </Button>
        ) : null}
        {acts.reinstate ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog("reinstate")} data-testid="run-reinstate">
            <RotateCcwIcon aria-hidden />
            {t("actions.reinstate")}
          </Button>
        ) : null}
        {linkToHistory && run.tutorId ? (
          <Link
            href={`/platform/marketplace/subscriptions/${run.tutorId}`}
            className="inline-flex min-h-11 items-center gap-1 rounded-full px-3 text-sm font-semibold text-primary underline-offset-4 hover:underline"
            data-testid="run-history-link"
          >
            {t("actions.history")}
            <ChevronRightIcon className="size-4 rtl:rotate-180" aria-hidden />
          </Link>
        ) : null}
      </div>
      {dialog === "extend" && run.subscriptionId ? <ExtendDialog subscriptionId={run.subscriptionId} onClose={() => setDialog(null)} /> : null}
      {(dialog === "suspend" || dialog === "reinstate") && run.subscriptionId ? <RunActDialog act={dialog} subscriptionId={run.subscriptionId} onClose={() => setDialog(null)} /> : null}
    </li>
  );
}

/** Extend a live run by whole days, with a reason code and an optional note (no `Idempotency-Key`; the API audits it). */
export function ExtendDialog({ subscriptionId, onClose }: { subscriptionId: string; onClose: () => void }) {
  const t = useTranslations("console.marketplace.subscriptions");
  const tr = useTranslations("console.marketplace.subscriptions.reasons");
  const tl = useTranslations("lessons.reasonDialog");
  const problemText = useProblemText();
  const refresh = useRefreshMarketplace();
  const [days, setDays] = useState("");
  const [reason, setReason] = useState<ListingActionReason | "">("");
  const [note, setNote] = useState("");
  const [shown, setShown] = useState(false);
  const parsedDays = parseExtendDays(days);
  const extend = useMutation({
    gcTime: 0,
    mutationFn: (body: { days: number; reasonCode: ListingActionReason; note?: string }) => extendRun(subscriptionId, body),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  return (
    <FormDialog
      icon={CalendarPlusIcon}
      title={t("extend.title")}
      description={t("extend.body")}
      submitLabel={t("extend.confirm")}
      pending={extend.isPending}
      error={extend.isError ? problemText(extend.error, t("actionFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShown(true);
        if (parsedDays === null || !reason || !noteFits(note)) return;
        const trimmed = note.trim();
        extend.mutate({ days: parsedDays, reasonCode: reason, ...(trimmed ? { note: trimmed } : {}) });
      }}
    >
      <FormField label={t("extend.days")} hint={t("extend.daysHint", { min: EXTEND_MIN_DAYS, max: EXTEND_MAX_DAYS })} error={shown && parsedDays === null ? t("extend.daysInvalid", { min: EXTEND_MIN_DAYS, max: EXTEND_MAX_DAYS }) : null}>
        {(props) => <Input {...props} inputMode="numeric" autoComplete="off" value={days} onChange={(e) => setDays(e.target.value)} data-testid="extend-days" />}
      </FormField>
      <ReasonSelect value={reason} onChange={setReason} label={t("reason")} error={shown && !reason ? tl("reasonRequired") : null} codeText={(code) => tr(code)} />
      <FormField label={tl("note")} hint={tl("noteHint", { max: ACTION_NOTE_MAX })} error={shown && !noteFits(note) ? tl("noteTooLong", { max: ACTION_NOTE_MAX }) : null}>
        {(props) => <Textarea {...props} value={note} maxLength={ACTION_NOTE_MAX * 2} onChange={(e) => setNote(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

function ReasonSelect({
  value,
  onChange,
  label,
  error,
  codeText,
}: {
  value: ListingActionReason | "";
  onChange: (code: ListingActionReason) => void;
  label: string;
  error: string | null;
  codeText: (code: ListingActionReason) => string;
}) {
  const tl = useTranslations("lessons.reasonDialog");
  return (
    <FormField label={label} error={error}>
      {(props) => (
        <Select value={value} onValueChange={(next) => onChange(next as ListingActionReason)}>
          <SelectTrigger {...props} className="w-full" data-testid="reason-select">
            <SelectValue placeholder={tl("choose")} />
          </SelectTrigger>
          <SelectContent>
            {LISTING_ACTION_REASONS.map((code) => (
              <SelectItem key={code} value={code}>
                {codeText(code)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      )}
    </FormField>
  );
}

/** Suspend a live run (it leaves the directory) or reinstate a suspended one, with a reason code and an optional note. */
function RunActDialog({ act, subscriptionId, onClose }: { act: "suspend" | "reinstate"; subscriptionId: string; onClose: () => void }) {
  const t = useTranslations("console.marketplace.subscriptions");
  const tr = useTranslations("console.marketplace.subscriptions.reasons");
  const problemText = useProblemText();
  const refresh = useRefreshMarketplace();
  const run = useMutation({
    gcTime: 0,
    mutationFn: (body: { reasonCode: ListingActionReason; note?: string }) => (act === "suspend" ? suspendRun(subscriptionId, body) : reinstateRun(subscriptionId, body)),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  return (
    <LessonReasonDialog<ListingActionReason>
      icon={act === "suspend" ? BanIcon : RotateCcwIcon}
      title={t(`${act}.title`)}
      description={t(`${act}.body`)}
      confirmLabel={t(`${act}.confirm`)}
      reasonLabel={t("reason")}
      codes={LISTING_ACTION_REASONS}
      codeText={(code) => tr(code)}
      noteMax={ACTION_NOTE_MAX}
      pending={run.isPending}
      error={run.isError ? problemText(run.error, t("actionFailed")) : null}
      onSubmit={(code, note) => run.mutate({ reasonCode: code, ...(note ? { note } : {}) })}
      onClose={onClose}
    />
  );
}

/**
 * `/platform/marketplace/subscriptions/{tutorId}`: one tutor's listing runs, invoices and the acts of operations on them (extend,
 * suspend, reinstate with reason, note, who and when). The tutor's id is the only thing in the address; the history is read when the
 * page opens and dropped soon after it is left. Notes are plain text.
 */
export function MarketplaceTutorHistory({ tutorId }: { tutorId: string }) {
  const t = useTranslations("console.marketplace");
  const query = useQuery({
    queryKey: mk.history(tutorId),
    queryFn: () => fetchListingHistory(tutorId),
    gcTime: MARKETPLACE_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const runs = query.data?.runs ?? [];
  const invoices = query.data?.invoices ?? [];
  const actions = query.data?.actions ?? [];
  return (
    <MarketplaceFrame page="subscriptions" title={t("history.title", { id: shortId(tutorId) })} description={t("history.subtitle")}>
      <Link href="/platform/marketplace/subscriptions" className="inline-flex min-h-11 w-fit items-center text-sm font-semibold text-primary underline-offset-4 hover:underline">
        {t("history.back")}
      </Link>
      <p className="font-mono text-xs break-all text-muted-foreground" data-testid="history-tutor-id">
        {tutorId}
      </p>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess ? (
        <>
          <section aria-labelledby="history-runs" className="flex flex-col gap-3">
            <h2 id="history-runs" className="text-lg font-bold">
              {t("history.runs")}
            </h2>
            {runs.length === 0 ? <EmptyNotice>{t("history.noRuns")}</EmptyNotice> : null}
            <ul className="flex flex-col gap-3" data-testid="history-runs">
              {runs.map((run) => (
                <RunRow key={run.subscriptionId} run={run} linkToHistory={false} />
              ))}
            </ul>
          </section>
          <section aria-labelledby="history-actions" className="flex flex-col gap-3">
            <h2 id="history-actions" className="text-lg font-bold">
              {t("history.actions")}
            </h2>
            {actions.length === 0 ? <EmptyNotice>{t("history.noActions")}</EmptyNotice> : null}
            <ul className="flex flex-col gap-2" data-testid="history-actions">
              {actions.map((entry) => (
                <ActionEntry key={entry.id} entry={entry} />
              ))}
            </ul>
          </section>
          <section aria-labelledby="history-invoices" className="flex flex-col gap-3">
            <h2 id="history-invoices" className="text-lg font-bold">
              {t("history.invoices")}
            </h2>
            {invoices.length === 0 ? <EmptyNotice>{t("history.noInvoices")}</EmptyNotice> : null}
            <ul className="flex flex-col gap-2" data-testid="history-invoices">
              {invoices.map((invoice) => (
                <InvoiceLine key={invoice.id} invoice={invoice} />
              ))}
            </ul>
          </section>
        </>
      ) : null}
    </MarketplaceFrame>
  );
}

function ActionEntry({ entry }: { entry: ListingActionEntry }) {
  const t = useTranslations("console.marketplace.history");
  const tr = useTranslations("console.marketplace.subscriptions.reasons");
  const ts = useTranslations("console.marketplace.subscriptions.status");
  const formatInstant = useFormatInstant();
  const action = knownOr<(typeof LISTING_ACTIONS)[number] | "">(entry.action, LISTING_ACTIONS, "");
  const reason = knownOr<ListingActionReason | "">(entry.reasonCode, LISTING_ACTION_REASONS, "");
  const status = (code: string | undefined) => {
    const known = knownOr<RunStatus | "">(code, RUN_STATUSES, "");
    return known ? ts(known) : (code ?? "");
  };
  return (
    <li className="flex flex-col gap-1 rounded-2xl border bg-card p-3" data-testid="history-action" data-action={entry.action}>
      <p className="font-semibold">
        {action ? t(`action.${action}`) : entry.action} · {reason ? tr(reason) : entry.reasonCode}
        {entry.days ? ` · ${t("days", { days: entry.days })}` : ""}
      </p>
      <p className="text-sm text-muted-foreground">
        {t("statusChange", { from: status(entry.statusBefore), to: status(entry.statusAfter) })}
        {entry.periodEndBefore && entry.periodEndAfter && entry.periodEndBefore !== entry.periodEndAfter
          ? ` · ${t("endChange", { from: formatInstant(entry.periodEndBefore), to: formatInstant(entry.periodEndAfter) })}`
          : ""}
      </p>
      <p className="text-sm text-muted-foreground">
        {entry.actedAt ? formatInstant(entry.actedAt) : ""}
        {entry.actedBy ? ` · ${t("by", { id: shortId(entry.actedBy) })}` : ""}
      </p>
      {entry.note ? (
        <p className="text-sm whitespace-pre-wrap" data-testid="history-note">
          {entry.note}
        </p>
      ) : null}
    </li>
  );
}

function InvoiceLine({ invoice }: { invoice: PlatformInvoice }) {
  const t = useTranslations("console.marketplace.history");
  const ti = useTranslations("console.billing.invoiceStatus");
  const amount = useAmount();
  const formatDate = useFormatDate();
  const status = invoiceStatusCode(invoice.status);
  return (
    <li className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border bg-card p-3" data-testid="history-invoice">
      <div className="min-w-0">
        <p className="font-mono text-sm font-semibold">{invoice.invoiceNo}</p>
        <p className="text-sm text-muted-foreground">{t("invoicePeriod", { from: formatDate(invoice.periodStart), to: formatDate(invoice.periodEnd) })}</p>
      </div>
      <div className="flex items-center gap-3">
        <span className="font-semibold tabular-nums">{amount(invoice.amountMinor, invoice.currencyCode)}</span>
        <ToneBadge tone={status === "PAID" ? "good" : status === "OVERDUE" ? "bad" : "neutral"}>{ti(status)}</ToneBadge>
      </div>
    </li>
  );
}
