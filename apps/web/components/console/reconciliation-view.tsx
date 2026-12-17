"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AlertTriangleIcon, ArrowRightLeftIcon, CheckCircle2Icon, ClockIcon, PlayIcon, SearchIcon, Undo2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { ListBody, Money, ToneBadge, useFeeList } from "@/components/fees/fees-ui";
import { NothingHere } from "@/components/moderation/nothing-here";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { StatTile } from "@/components/school/stat-tile";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import {
  DISCREPANCY_KINDS,
  DISCREPANCY_STATUSES,
  discrepancyTone,
  effectsByOwner,
  IGNORE_CODES,
  isKnownEffect,
  mayOfferReversal,
  payableKey,
  referenceProblem,
  resolveCodesFor,
  REVERSAL_REASONS,
  type DiscrepancyKind,
  type DiscrepancyStatus,
  type IgnoreCode,
  type ResolveCode,
  type ReversalReason,
} from "@/lib/reconciliation/core";
import {
  fetchDiscrepancies,
  fetchDiscrepancy,
  fetchOverview,
  fetchPreview,
  fetchRuns,
  ignoreDiscrepancy,
  lookupPayment,
  rc,
  RECONCILIATION_GC_MS,
  requestRun,
  resolveDiscrepancy,
  reversePayment,
  type Discrepancy,
  type Payment,
  type Run,
} from "@/lib/reconciliation/queries";
import { useCan } from "./console-context";
import { FormField } from "./form-field";
import { SECTION_ICONS } from "./section-icons";
import { useSubmit } from "./use-submit";

/**
 * `/platform/reconciliation` (M29): platform finance compares our payments with the providers' own answers. Discrepancies (decided once,
 * with a reason), the runs ("Run now"), finding a payment by a reference, and marking a payment reversed after a confirmation that names
 * what each owner will do (the API's effect codes, never computed here). Every refusal is the API's sentence. A reference typed to find a
 * payment lives in component state only and goes through a dropped mutation; amounts and references stay in TanStack memory (`rc` keys).
 */
export function ReconciliationView() {
  const t = useTranslations("console.reconciliation");
  const can = useCan(P.paymentsReconcile);
  if (!can) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={SECTION_ICONS.reconciliation} title={t("title")} description={t("subtitle")} />
      <OverviewTiles />
      <Tabs defaultValue="discrepancies">
        <TabsList aria-label={t("tabsLabel")} className="h-auto w-full justify-start gap-1 overflow-x-auto sm:w-fit">
          {(["discrepancies", "runs", "lookup"] as const).map((tab) => (
            <TabsTrigger key={tab} value={tab} className="min-h-11 shrink-0 px-4">
              {t(`tabs.${tab}`)}
            </TabsTrigger>
          ))}
        </TabsList>
        <TabsContent value="discrepancies" className="mt-4">
          <Discrepancies />
        </TabsContent>
        <TabsContent value="runs" className="mt-4">
          <Runs />
        </TabsContent>
        <TabsContent value="lookup" className="mt-4">
          <Lookup />
        </TabsContent>
      </Tabs>
    </div>
  );
}

function useOverview() {
  return useQuery({ queryKey: rc.overview, queryFn: fetchOverview, gcTime: RECONCILIATION_GC_MS });
}

function OverviewTiles() {
  const t = useTranslations("console.reconciliation");
  const format = useFormatInstant();
  const overview = useOverview();
  const data = overview.data;
  if (!data) return null;
  return (
    <div className="flex flex-col gap-3">
      {!data.enabled ? (
        <p role="status" className="max-w-3xl rounded-2xl border p-3 text-sm text-muted-foreground">
          {t("offNote")}
        </p>
      ) : null}
      <div className="grid gap-3 sm:grid-cols-3">
        <StatTile icon={AlertTriangleIcon} tone={data.openDiscrepancies > 0 ? "sunshine" : "meadow"} value={data.openDiscrepancies} label={t("overview.open")} />
        <StatTile icon={ClockIcon} tone="sky" value={data.windowDays} label={t("overview.window")} />
        <StatTile
          icon={CheckCircle2Icon}
          tone="grape"
          value={data.lastRun?.finishedAt ? format(data.lastRun.finishedAt) : t("overview.never")}
          label={t("overview.lastRun")}
        />
      </div>
      {data.openRun ? <ToneBadge tone="warn">{t("overview.openRun")}</ToneBadge> : null}
    </div>
  );
}

// --- discrepancies -----------------------------------------------------------------------------------------

function Discrepancies() {
  const t = useTranslations("console.reconciliation.discrepancies");
  const tk = useTranslations("console.reconciliation.kind");
  const ts = useTranslations("console.reconciliation.status");
  const [status, setStatus] = useState<DiscrepancyStatus | "">("OPEN");
  const [kind, setKind] = useState<DiscrepancyKind | "">("");
  const [open, setOpen] = useState<string | null>(null);
  const list = useFeeList(rc.discrepancies(status, kind), (cursor) => fetchDiscrepancies(status, kind, cursor));
  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap gap-3">
        <SelectField
          className="w-full sm:w-56"
          label={t("status")}
          value={status}
          onChange={(v) => setStatus(v as DiscrepancyStatus | "")}
          noneLabel={t("all")}
          options={DISCREPANCY_STATUSES.map((s) => ({ value: s, label: ts(s) }))}
        />
        <SelectField
          className="w-full sm:w-64"
          label={t("kind")}
          value={kind}
          onChange={(v) => setKind(v as DiscrepancyKind | "")}
          noneLabel={t("all")}
          options={DISCREPANCY_KINDS.map((k) => ({ value: k, label: tk(k) }))}
        />
      </div>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={ArrowRightLeftIcon}>
        {(rows: Discrepancy[]) => (
          <ul className="flex flex-col gap-3">
            {rows.map((d) => (
              <DiscrepancyRow key={d.id} discrepancy={d} onOpen={() => setOpen(d.id)} />
            ))}
          </ul>
        )}
      </ListBody>
      {open ? <DiscrepancyDialog discrepancyId={open} onClose={() => setOpen(null)} /> : null}
    </div>
  );
}

function Observed({ d }: { d: Discrepancy }) {
  const t = useTranslations("console.reconciliation");
  return (
    <dl className="grid gap-1 text-sm sm:grid-cols-2">
      <div>
        <dt className="text-muted-foreground">{t("discrepancies.ours")}</dt>
        <dd>
          {t(`paymentStatus.${d.ourStatus as "SUCCEEDED"}`)} · <Money minor={d.ourAmountMinor} currency={d.ourCurrencyCode} />
        </dd>
      </div>
      <div>
        <dt className="text-muted-foreground">{t("discrepancies.theirs")}</dt>
        <dd>
          {d.providerStatus ? t(`paymentStatus.${d.providerStatus as "SUCCEEDED"}`) : t("discrepancies.noAnswer")}
          {d.providerAmountMinor != null && d.providerCurrencyCode ? (
            <>
              {" · "}
              <Money minor={d.providerAmountMinor} currency={d.providerCurrencyCode} />
            </>
          ) : d.providerAmountMinor != null ? (
            <span className="tabular-nums"> · {d.providerAmountMinor}</span>
          ) : null}
        </dd>
      </div>
    </dl>
  );
}

function DiscrepancyRow({ discrepancy: d, onOpen }: { discrepancy: Discrepancy; onOpen: () => void }) {
  const t = useTranslations("console.reconciliation");
  const format = useFormatInstant();
  return (
    <li className="flex flex-col gap-3 rounded-2xl border p-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex min-w-0 flex-col">
          <span className="font-semibold">{t(`kind.${d.kind}`)}</span>
          <span className="text-sm text-muted-foreground">
            {d.providerCode} · {t("discrepancies.detected")} {format(d.detectedAt)} · {t("discrepancies.seenCount")} {d.seenCount}
          </span>
        </div>
        <ToneBadge tone={discrepancyTone(d.status as DiscrepancyStatus)}>{t(`status.${d.status}`)}</ToneBadge>
      </div>
      <Observed d={d} />
      <div>
        <Button variant="outline" className="min-h-11" onClick={onOpen}>
          {t("discrepancies.open")}
        </Button>
      </div>
    </li>
  );
}

type Dialog = "resolve" | "ignore" | "reverse" | null;

function DiscrepancyDialog({ discrepancyId, onClose }: { discrepancyId: string; onClose: () => void }) {
  const t = useTranslations("console.reconciliation");
  const format = useFormatInstant();
  const [dialog, setDialog] = useState<Dialog>(null);
  const detail = useQuery({ queryKey: rc.discrepancy(discrepancyId), queryFn: () => fetchDiscrepancy(discrepancyId), gcTime: RECONCILIATION_GC_MS });
  const d = detail.data?.discrepancy;
  const payment = detail.data?.payment;
  if (dialog === "resolve" && d) return <ResolveDialog d={d} verification={payment?.verificationStatus} onClose={() => setDialog(null)} />;
  if (dialog === "ignore" && d) return <IgnoreDialog d={d} onClose={() => setDialog(null)} />;
  if (dialog === "reverse" && payment) return <ReversalDialog payment={payment} discrepancyId={discrepancyId} onClose={() => setDialog(null)} />;
  return (
    <FormDialog
      icon={ArrowRightLeftIcon}
      title={d ? t(`kind.${d.kind}`) : t("tabs.discrepancies")}
      submitLabel={t("discrepancies.close")}
      hideCancel
      onClose={onClose}
      onSubmit={onClose}
    >
      {detail.isPending ? <p role="status">{t("reversal.loading")}</p> : null}
      {detail.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {errorMessage(detail.error, t("discrepancies.loadFailed"))}
        </p>
      ) : null}
      {d && payment ? (
        <div className="flex flex-col gap-4">
          <Observed d={d} />
          <PaymentCard payment={payment} />
          {d.status !== "OPEN" ? (
            <p className="text-sm text-muted-foreground">
              {t(`status.${d.status}`)}: {d.resolutionCode ? <DecisionLabel code={d.resolutionCode} /> : null} · {t("discrepancies.decidedBy")}{" "}
              {d.resolvedAt ? format(d.resolvedAt) : ""} {d.resolvedBy ? "" : t("discrepancies.system")}
            </p>
          ) : (
            <div className="flex flex-wrap gap-2">
              <Button className="min-h-11" onClick={() => setDialog("resolve")}>
                {t("discrepancies.resolve")}
              </Button>
              <Button variant="outline" className="min-h-11" onClick={() => setDialog("ignore")}>
                {t("discrepancies.ignore")}
              </Button>
              {mayOfferReversal(payment) ? (
                <Button variant="outline" className="min-h-11" onClick={() => setDialog("reverse")}>
                  <Undo2Icon className="size-4" aria-hidden />
                  {t("discrepancies.reverse")}
                </Button>
              ) : null}
            </div>
          )}
          {detail.data && detail.data.history.length > 1 ? (
            <div className="flex flex-col gap-1">
              <h3 className="text-sm font-semibold">{t("discrepancies.history")}</h3>
              <ul className="text-sm text-muted-foreground">
                {detail.data.history.map((h) => (
                  <li key={h.id}>
                    {format(h.detectedAt)} · {t(`kind.${h.kind}`)} · {t(`status.${h.status}`)}
                  </li>
                ))}
              </ul>
            </div>
          ) : null}
        </div>
      ) : null}
    </FormDialog>
  );
}

const RESOLUTION_LABELS = ["PROVIDER_CORRECTED", "RETURNED_TO_PAYER", "RECORDED_ELSEWHERE", "OTHER", "AUTO_APPLIED", "REVERSAL_RECORDED"] as const;

/** A decision's code in words (a resolution or an ignore reason); an unknown code as it is. */
function DecisionLabel({ code }: { code: string }) {
  const t = useTranslations("console.reconciliation");
  const resolution = RESOLUTION_LABELS.find((c) => c === code);
  if (resolution) return <>{t(`resolution.${resolution}`)}</>;
  const ignore = IGNORE_CODES.find((c) => c === code);
  if (ignore) return <>{t(`ignoreReason.${ignore}`)}</>;
  return <>{code}</>;
}

/** A decision on a discrepancy: nothing kept (`gcTime: 0`), the lists read again, the API's sentence on a refusal. */
function useDecide<V>(fn: (vars: V) => Promise<unknown>, done: string) {
  const t = useTranslations("console.reconciliation");
  const queryClient = useQueryClient();
  return useMutation({
    gcTime: 0,
    mutationFn: fn,
    onSuccess: async () => {
      toast.success(done);
      await queryClient.invalidateQueries({ queryKey: rc.all });
    },
    onError: (error) => toast.error(errorMessage(error, t("actFailed"))),
  });
}

function ResolveDialog({ d, verification, onClose }: { d: Discrepancy; verification?: string; onClose: () => void }) {
  const t = useTranslations("console.reconciliation");
  const codes = resolveCodesFor(d.kind as DiscrepancyKind, verification);
  const [code, setCode] = useState<ResolveCode>(codes[0] ?? "OTHER");
  const [reference, setReference] = useState("");
  const [tried, setTried] = useState(false);
  const needsReference = code === "RETURNED_TO_PAYER";
  const problem = needsReference ? referenceProblem(reference) : reference.trim() ? referenceProblem(reference) : null;
  const act = useDecide((vars: { code: ResolveCode; reference?: string }) => resolveDiscrepancy(d.id, vars.code, vars.reference), t("done.resolve"));
  return (
    <FormDialog
      icon={CheckCircle2Icon}
      title={t("resolveTitle")}
      description={t("resolveNote")}
      submitLabel={t("discrepancies.resolve")}
      pending={act.isPending}
      error={act.isError ? errorMessage(act.error, t("actFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setTried(true);
        if (!problem) act.mutate({ code, reference: reference.trim() || undefined }, { onSuccess: onClose });
      }}
    >
      <SelectField
        label={t("reasonLabel")}
        value={code}
        onChange={(v) => setCode(v as ResolveCode)}
        options={codes.map((c) => ({ value: c, label: t(`resolution.${c}`) }))}
      />
      <FormField label={t("referenceLabel")} error={tried && problem ? t(`referenceProblems.${problem}`) : null}>
        {(props) => (
          <Input {...props} className="h-11 rounded-xl" autoComplete="off" maxLength={100} value={reference} onChange={(e) => setReference(e.target.value)} />
        )}
      </FormField>
    </FormDialog>
  );
}

function IgnoreDialog({ d, onClose }: { d: Discrepancy; onClose: () => void }) {
  const t = useTranslations("console.reconciliation");
  const [code, setCode] = useState<IgnoreCode>("KNOWN_PROVIDER_ISSUE");
  const act = useDecide((c: IgnoreCode) => ignoreDiscrepancy(d.id, c), t("done.ignore"));
  return (
    <FormDialog
      icon={ArrowRightLeftIcon}
      title={t("ignoreTitle")}
      description={t("ignoreNote")}
      submitLabel={t("discrepancies.ignore")}
      pending={act.isPending}
      error={act.isError ? errorMessage(act.error, t("actFailed")) : null}
      onClose={onClose}
      onSubmit={() => act.mutate(code, { onSuccess: onClose })}
    >
      <SelectField
        label={t("reasonLabel")}
        value={code}
        onChange={(v) => setCode(v as IgnoreCode)}
        options={IGNORE_CODES.map((c) => ({ value: c, label: t(`ignoreReason.${c}`) }))}
      />
    </FormDialog>
  );
}

// --- a payment and its reversal -----------------------------------------------------------------------------

function PaymentCard({ payment }: { payment: Payment }) {
  const t = useTranslations("console.reconciliation");
  const format = useFormatInstant();
  const rows: [string, React.ReactNode][] = [
    [t("payment.amount"), <Money key="a" minor={payment.amountMinor} currency={payment.currencyCode} />],
    [t("payment.status"), t(`paymentStatus.${payment.status as "SUCCEEDED"}`)],
    [t("payment.verification"), t(`verification.${payment.verificationStatus as "VERIFIED"}`)],
    [t("payment.payable"), t(`payable.${payableKey(payment.payableType)}`)],
    [t("payment.provider"), payment.providerCode],
    [t("payment.merchantReference"), <span key="m" className="break-all font-mono">{payment.merchantReference}</span>],
    [t("payment.providerReference"), <span key="p" className="break-all font-mono">{payment.providerReference ?? "—"}</span>],
    [t("payment.initiated"), format(payment.initiatedAt)],
    [t("payment.completed"), payment.completedAt ? format(payment.completedAt) : "—"],
    [t("payment.lastChecked"), payment.reconciledAt ? format(payment.reconciledAt) : "—"],
  ];
  if (payment.reversal?.reversedAt) {
    rows.push([t("payment.reversed"), `${format(payment.reversal.reversedAt)} · ${payment.reversal.providerReference ?? ""}`]);
  }
  return (
    <section aria-label={t("payment.title")} className="rounded-2xl border p-4">
      <dl className="grid gap-2 text-sm sm:grid-cols-2">
        {rows.map(([label, value]) => (
          <div key={label} className="flex flex-col">
            <dt className="text-muted-foreground">{label}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}

function ReversalDialog({ payment, discrepancyId, onClose }: { payment: Payment; discrepancyId?: string; onClose: () => void }) {
  const t = useTranslations("console.reconciliation");
  const preview = useQuery({ queryKey: rc.preview(payment.id), queryFn: () => fetchPreview(payment.id), gcTime: 0, refetchOnWindowFocus: false });
  const [reason, setReason] = useState<ReversalReason>("REFUND_OUTSIDE");
  const [reference, setReference] = useState("");
  const [final, setFinal] = useState(false);
  const [tried, setTried] = useState(false);
  const problem = referenceProblem(reference);
  const reverse = useSubmit<{ reasonCode: ReversalReason; providerReference: string; discrepancyId?: string }, unknown>({
    mutationFn: (body, key) => reversePayment(payment.id, body, key),
    invalidate: [rc.all],
    successMessage: t("done.reverse"),
    errorFallback: t("actFailed"),
    toastOnError: false,
    gcTime: 0,
  });
  const allowed = preview.data?.allowed === true;
  return (
    <FormDialog
      icon={Undo2Icon}
      title={t("reversal.title")}
      description={t("reversal.note")}
      submitLabel={t("reversal.confirm")}
      pending={reverse.isPending}
      error={reverse.isError ? errorMessage(reverse.error, t("actFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setTried(true);
        if (allowed && final && !problem) {
          reverse.mutate({ reasonCode: reason, providerReference: reference.trim(), discrepancyId }, { onSuccess: onClose });
        }
      }}
    >
      <PaymentCard payment={payment} />
      {preview.isPending ? <p role="status">{t("reversal.loading")}</p> : null}
      {preview.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {errorMessage(preview.error, t("reversal.loadFailed"))}
        </p>
      ) : null}
      {preview.data && !preview.data.allowed ? (
        <div role="alert" className="rounded-2xl border border-destructive/40 p-3 text-sm">
          <p className="font-semibold">{t("reversal.refusedTitle")}</p>
          {/* the API's own sentence for the owner's reason, in the viewer's language */}
          <p>{preview.data.refusalMessage ?? preview.data.refusalCode}</p>
        </div>
      ) : null}
      {allowed ? (
        <>
          <section aria-label={t("reversal.effectsTitle")} className="flex flex-col gap-2">
            <h3 className="text-sm font-semibold">{t("reversal.effectsTitle")}</h3>
            {preview.data && preview.data.effects.length > 0 ? (
              effectsByOwner(preview.data.effects).map((group) => (
                <div key={group.owner} className="rounded-xl border p-3">
                  <p className="text-sm font-semibold">{t(`owner.${group.owner}`)}</p>
                  <ul className="list-disc ps-5 text-sm">
                    {group.effects.map((e) => (
                      <li key={e}>{isKnownEffect(e) ? t(`effect.${e}`) : e}</li>
                    ))}
                  </ul>
                </div>
              ))
            ) : (
              <p className="text-sm text-muted-foreground">{t("reversal.noEffects")}</p>
            )}
          </section>
          <SelectField
            label={t("reversal.reason")}
            value={reason}
            onChange={(v) => setReason(v as ReversalReason)}
            options={REVERSAL_REASONS.map((r) => ({ value: r, label: t(`reversal.reasonOptions.${r}`) }))}
          />
          <FormField label={t("reversal.reference")} error={tried && problem ? t(`referenceProblems.${problem}`) : null}>
            {(props) => (
              <Input {...props} className="h-11 rounded-xl" autoComplete="off" maxLength={100} value={reference} onChange={(e) => setReference(e.target.value)} />
            )}
          </FormField>
          <CheckboxField label={t("reversal.final")} checked={final} onChange={setFinal} />
        </>
      ) : null}
    </FormDialog>
  );
}

// --- runs --------------------------------------------------------------------------------------------------

function Runs() {
  const t = useTranslations("console.reconciliation.runs");
  const format = useFormatInstant();
  const overview = useOverview();
  const list = useFeeList(rc.runs, (cursor) => fetchRuns(cursor));
  const td = useTranslations("console.reconciliation.done");
  const run = useSubmit<void, Run>({
    mutationFn: (_, key) => requestRun(key),
    invalidate: [rc.all],
    successMessage: td("run"),
    errorFallback: t("loadFailed"),
    gcTime: 0,
  });
  const blocked = !overview.data?.enabled || Boolean(overview.data?.openRun);
  return (
    <div className="flex flex-col gap-4">
      <div>
        <Button className="min-h-11" disabled={blocked || run.isPending} onClick={() => run.mutate()}>
          <PlayIcon className="size-4" aria-hidden />
          {t("runNow")}
        </Button>
      </div>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={ClockIcon}>
        {(rows: Run[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("requested")}</TableHead>
                  <TableHead>{t("failure")}</TableHead>
                  <TableHead className="text-end">{t("checked")}</TableHead>
                  <TableHead className="text-end">{t("applied")}</TableHead>
                  <TableHead className="text-end">{t("found")}</TableHead>
                  <TableHead className="text-end">{t("errors")}</TableHead>
                  <TableHead className="text-end">{t("deferred")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((r) => (
                  <TableRow key={r.id}>
                    <TableCell className="whitespace-normal">
                      <span className="block font-semibold">{format(r.requestedAt)}</span>
                      <span className="text-sm text-muted-foreground">
                        {t(`trigger.${r.trigger}`)} · {t(`status.${r.status}`)}
                      </span>
                    </TableCell>
                    <TableCell className="font-mono text-sm">{r.failureCode ?? "—"}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.checked}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.applied}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.discrepancies}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.providerErrors}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.deferred}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </ListBody>
    </div>
  );
}

// --- find a payment ----------------------------------------------------------------------------------------

function Lookup() {
  const t = useTranslations("console.reconciliation");
  const [reference, setReference] = useState("");
  const [found, setFound] = useState<Payment | null>(null);
  const [reversing, setReversing] = useState(false);
  // the reference goes in the body once; nothing of it is kept by TanStack (gcTime 0) or anywhere but this state
  const lookup = useMutation({ gcTime: 0, mutationFn: (value: string) => lookupPayment(value) });
  return (
    <div className="flex max-w-3xl flex-col gap-4">
      <form
        className="flex flex-wrap items-end gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          const value = reference.trim();
          if (!value) return;
          lookup.mutate(value, {
            onSuccess: (payment) => {
              setFound(payment);
              lookup.reset();
            },
            onError: () => setFound(null),
          });
        }}
      >
        <FormField label={t("lookup.label")} hint={t("lookup.hint")} className="w-full sm:w-96">
          {(props) => (
            <Input {...props} className="h-11 rounded-xl" autoComplete="off" maxLength={200} value={reference} onChange={(e) => setReference(e.target.value)} />
          )}
        </FormField>
        <Button type="submit" className="min-h-11" disabled={lookup.isPending}>
          <SearchIcon className="size-4" aria-hidden />
          {t("lookup.submit")}
        </Button>
      </form>
      {lookup.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {errorMessage(lookup.error, t("lookup.failed"))}
        </p>
      ) : null}
      {found ? (
        <div className="flex flex-col gap-3">
          <PaymentCard payment={found} />
          {mayOfferReversal(found) ? (
            <div>
              <Button variant="outline" className="min-h-11" onClick={() => setReversing(true)}>
                <Undo2Icon className="size-4" aria-hidden />
                {t("discrepancies.reverse")}
              </Button>
            </div>
          ) : null}
        </div>
      ) : null}
      {reversing && found ? (
        <ReversalDialog
          payment={found}
          onClose={() => {
            setReversing(false);
            setFound(null);
          }}
        />
      ) : null}
    </div>
  );
}
