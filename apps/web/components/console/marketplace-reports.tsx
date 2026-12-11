"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { BarChart3Icon, CalendarCheckIcon, DownloadIcon, GraduationCapIcon, HouseIcon, Loader2Icon, StoreIcon, UsersIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useDisplayPlace } from "@/components/display-context";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { ChipGroup } from "@/components/moderation/chips";
import { StatTile } from "@/components/school/stat-tile";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
  DELIVERY_MODES,
  MARKETPLACE_GC_MS,
  RUN_STATUSES,
  TEACHING_TYPES,
  downloadReportCsv,
  fetchReport,
  mk,
  type DeliveryMode,
  type ReportFilters,
  type RunStatus,
  type TeachingType,
  type TutoringReport,
} from "@/lib/console/marketplace";
import { defaultReportRange, reportRangeProblem } from "@/lib/console/marketplace-access";
import { CLASSROOM_DIMENSIONS, bpsToPercent, formatMicro, summarizeReport, type ClassroomDimension, type HeadlineId, type MoneySummary } from "@/lib/console/marketplace-report";
import { formatMoney } from "@/lib/fees/money";
import { saveBlob } from "@/lib/points/queries";
import { dayIn } from "@/lib/tutoring/week";
import { knownOr } from "@/lib/tutors/view";
import { FormField } from "./form-field";
import { CountrySelect, MarketplaceFrame } from "./marketplace-parts";
import { ProblemNotice } from "./problem-notice";
import { EmptyNotice, LoadingRows } from "./states";

const HEADLINE_ICONS: Record<HeadlineId, typeof StoreIcon> = {
  tutorsRegistered: GraduationCapIcon,
  trialsStarted: StoreIcon,
  runsPaid: StoreIcon,
  bookingsPaid: CalendarCheckIcon,
  groupSectionsPublished: UsersIcon,
  groupEnrolmentsPaid: UsersIcon,
  homeRequestsCreated: HouseIcon,
};

/**
 * `/platform/marketplace/reports` (finance): the marketplace report for a range of dates, a country, a teaching type and a delivery
 * mode. Counts come from the nightly aggregates, money is summed by the API per currency (never added up across currencies here),
 * classroom seconds are shown as minutes. Each reading is audited and rate limited, so the report is asked for on a button press;
 * filters are dates and codes and live in this page's state. The CSV is the same report, downloaded through the BFF.
 */
export function MarketplaceReportsView() {
  const t = useTranslations("console.marketplace.reports");
  const zone = useDisplayPlace()?.timeZone ?? "UTC";
  const [draft, setDraft] = useState<ReportFilters>(() => defaultReportRange(dayIn(Date.now(), zone)));
  const [asked, setAsked] = useState<ReportFilters | null>(null);
  const [shown, setShown] = useState(false);
  const problem = reportRangeProblem(draft.from, draft.to);
  const report = useQuery({
    queryKey: mk.report(asked ?? { from: "", to: "" }),
    queryFn: () => fetchReport(asked as ReportFilters),
    enabled: asked !== null,
    gcTime: MARKETPLACE_GC_MS,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const csv = useMutation({ gcTime: 0, mutationFn: (filters: ReportFilters) => downloadReportCsv(filters).then((blob) => saveBlob(blob, "marketplace-report.csv")) });
  const set = (patch: Partial<ReportFilters>) => setDraft((d) => ({ ...d, ...patch }));

  return (
    <MarketplaceFrame page="reports" title={t("title")} description={t("subtitle")}>
      <form
        noValidate
        className="flex flex-col gap-4 rounded-2xl border bg-card p-3"
        onSubmit={(event) => {
          event.preventDefault();
          setShown(true);
          if (!problem) setAsked({ ...draft });
        }}
      >
        <div className="flex flex-wrap items-start gap-4">
          <FormField label={t("from")} className="w-48">
            {(props) => <Input {...props} type="date" value={draft.from} max={draft.to || undefined} onChange={(e) => set({ from: e.target.value })} data-testid="report-from" />}
          </FormField>
          <FormField label={t("to")} className="w-48">
            {(props) => <Input {...props} type="date" value={draft.to} min={draft.from || undefined} onChange={(e) => set({ to: e.target.value })} data-testid="report-to" />}
          </FormField>
          <CountrySelect value={draft.countryCode ?? ""} onChange={(code) => set({ countryCode: code || undefined })} label={t("country")} anyLabel={t("anyCountry")} />
        </div>
        <p className="text-sm text-muted-foreground">{t("rangeHint")}</p>
        {shown && problem ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {t(`rangeProblems.${problem}`)}
          </p>
        ) : null}
        <ChipGroup<string>
          label={t("teachingType")}
          testId="report-teaching"
          value={draft.teachingType ?? ""}
          options={[{ value: "", label: t("any") }, ...TEACHING_TYPES.map((value) => ({ value: value as string, label: t(`teaching.${value}`) }))]}
          onChange={(value) => set({ teachingType: (value || undefined) as TeachingType | undefined })}
        />
        <ChipGroup<string>
          label={t("deliveryMode")}
          testId="report-delivery"
          value={draft.deliveryMode ?? ""}
          options={[{ value: "", label: t("any") }, ...DELIVERY_MODES.map((value) => ({ value: value as string, label: t(`delivery.${value}`) }))]}
          onChange={(value) => set({ deliveryMode: (value || undefined) as DeliveryMode | undefined })}
        />
        <div className="flex flex-wrap gap-2">
          <Button type="submit" className="min-h-11" data-testid="report-show">
            <BarChart3Icon aria-hidden />
            {t("show")}
          </Button>
          <Button
            type="button"
            variant="outline"
            className="min-h-11"
            disabled={!!problem || csv.isPending}
            onClick={() => {
              setShown(true);
              if (!problem) csv.mutate({ ...draft });
            }}
            data-testid="report-csv"
          >
            {csv.isPending ? <Loader2Icon className="animate-spin" aria-hidden /> : <DownloadIcon aria-hidden />}
            {t("csv")}
          </Button>
        </div>
        {csv.isError ? <ProblemNotice error={csv.error} fallback={t("csvFailed")} /> : null}
      </form>
      {asked === null ? <EmptyNotice icon={BarChart3Icon}>{t("pick")}</EmptyNotice> : null}
      {asked !== null && report.isPending ? <LoadingRows rows={4} /> : null}
      {report.isError ? <ProblemNotice error={report.error} fallback={t("loadFailed")} /> : null}
      {report.data ? <ReportBody report={report.data} /> : null}
    </MarketplaceFrame>
  );
}

/** The report: key counts, tutors by run status, classroom minutes, money per currency and the classroom provider's cost. */
export function ReportBody({ report }: { report: TutoringReport }) {
  const t = useTranslations("console.marketplace.reports");
  const ts = useTranslations("console.marketplace.subscriptions.status");
  const formatInstant = useFormatInstant();
  const formatDate = useFormatDate();
  const locale = useLocale();
  const summary = summarizeReport(report);
  const classroom = report.classroom;
  return (
    <div className="flex flex-col gap-6" data-testid="report-body">
      <p className="text-sm text-muted-foreground" data-testid="report-generated">
        {t("generated", { from: formatDate(report.from), to: formatDate(report.to), when: report.generatedAt ? formatInstant(report.generatedAt) : "" })}
      </p>
      <section aria-labelledby="report-counts" className="flex flex-col gap-3">
        <h2 id="report-counts" className="text-lg font-bold">
          {t("countsHeading")}
        </h2>
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <StatTile icon={StoreIcon} tone="sunshine" value={summary.visibleListings} label={t("visibleListings")} testId="report-visible" />
          {(Object.keys(summary.headline) as HeadlineId[]).map((id) => (
            <StatTile key={id} icon={HEADLINE_ICONS[id]} tone="grape" value={summary.headline[id]} label={t(`headline.${id}`)} testId={`report-${id}`} />
          ))}
        </div>
      </section>
      <section aria-labelledby="report-runs" className="flex flex-col gap-2">
        <h2 id="report-runs" className="text-lg font-bold">
          {t("runsHeading")}
        </h2>
        {summary.runsByStatus.length === 0 ? <p className="text-sm text-muted-foreground">{t("none")}</p> : null}
        <ul className="flex flex-wrap gap-2" data-testid="report-runs">
          {summary.runsByStatus.map((row) => {
            const known = knownOr<RunStatus | "">(row.status, RUN_STATUSES, "");
            return (
              <li key={row.status} className="rounded-full border bg-card px-3 py-1 text-sm">
                {known ? ts(known) : row.status}: <span className="font-semibold tabular-nums">{row.count}</span>
              </li>
            );
          })}
        </ul>
      </section>
      <section aria-labelledby="report-classroom" className="flex flex-col gap-2">
        <h2 id="report-classroom" className="text-lg font-bold">
          {t("classroomHeading")}
        </h2>
        <p className="text-sm" data-testid="report-total-minutes">
          {t("totalMinutes", { minutes: summary.totalClassroomMinutes })}
        </p>
        <ul className="grid gap-2 sm:grid-cols-2" data-testid="report-classroom">
          {summary.classroom.map((row) => {
            const known = knownOr<ClassroomDimension | "">(row.dimension, CLASSROOM_DIMENSIONS, "");
            return (
              <li key={row.dimension} className="rounded-2xl border bg-card p-3 text-sm">
                <span className="font-semibold">{known ? t(`classroom.${known}`) : row.dimension}</span>
                <span className="block text-muted-foreground">{t("seatsMinutes", { seats: row.seats, minutes: row.minutes })}</span>
              </li>
            );
          })}
        </ul>
        {classroom ? (
          <div className="flex flex-col gap-1 text-sm text-muted-foreground" data-testid="report-provider">
            <p>
              {t("providerCost", {
                estimated: formatMicro(classroom.estimatedCostMicro, classroom.costCurrency, locale),
                reconciled: formatMicro(classroom.reconciledCostMicro, classroom.costCurrency, locale),
              })}
            </p>
            <p>{t("included", { video: classroom.includedMinutesVideo ?? 0, audio: classroom.includedMinutesAudio ?? 0 })}</p>
          </div>
        ) : null}
      </section>
      <section aria-labelledby="report-money" className="flex flex-col gap-3">
        <h2 id="report-money" className="text-lg font-bold">
          {t("moneyHeading")}
        </h2>
        <p className="text-sm text-muted-foreground">{t("moneyNote", { pct: bpsToPercent(report.processingCostBps) })}</p>
        {summary.money.length === 0 ? <EmptyNotice>{t("noMoney")}</EmptyNotice> : null}
        {summary.money.map((money) => (
          <MoneyCard key={money.currencyCode} money={money} />
        ))}
      </section>
      {summary.other.length > 0 ? (
        <section aria-labelledby="report-other" className="flex flex-col gap-2">
          <h2 id="report-other" className="text-lg font-bold">
            {t("otherHeading")}
          </h2>
          <ul className="flex flex-col gap-1 text-sm">
            {summary.other.map((row) => (
              <li key={`${row.metric}:${row.dimension ?? ""}`}>
                {row.description ?? row.metric}
                {row.dimension ? ` (${row.dimension})` : ""}: <span className="font-semibold tabular-nums">{row.count}</span>
              </li>
            ))}
          </ul>
        </section>
      ) : null}
    </div>
  );
}

function MoneyCard({ money }: { money: MoneySummary }) {
  const t = useTranslations("console.marketplace.reports.money");
  const locale = useLocale();
  const { line, currencyCode } = money;
  const m = (minor: number | undefined) => formatMoney(minor ?? 0, currencyCode, locale);
  return (
    <div className="flex flex-col gap-2 rounded-3xl border bg-card p-4" data-testid="report-money" data-currency={currencyCode}>
      <h3 className="text-base font-extrabold">{currencyCode}</h3>
      <dl className="grid gap-x-6 gap-y-1 text-sm sm:grid-cols-2">
        <Row label={t("familyPayments", { count: line.familyPaymentsCount ?? 0 })}>{m(line.familyPaymentsMinor)}</Row>
        <Row label={t("commission")}>{m(line.commissionMinor)}</Row>
        <Row label={t("earningsAccrued")}>{m(line.earningsAccruedMinor)}</Row>
        <Row label={t("tutorPending")}>{m(line.tutorPendingMinor)}</Row>
        <Row label={t("tutorAvailable")}>{m(line.tutorAvailableMinor)}</Row>
        <Row label={t("payoutsPaid", { count: line.payoutsPaidCount ?? 0 })}>{m(line.payoutsPaidMinor)}</Row>
        <Row label={t("payoutsPending", { count: line.payoutsPendingCount ?? 0 })}>{m(line.payoutsPendingMinor)}</Row>
        <Row label={t("refunds", { count: line.refundsCount ?? 0 })}>{m(line.refundsMinor)}</Row>
        <Row label={t("refundsRecorded")}>{m(line.refundsRecordedMinor)}</Row>
        <Row label={t("processingCost")}>{m(line.processingCostMinor)}</Row>
        {money.rateMissing ? null : (
          <>
            <Row label={t("providerEstimated")}>{m(line.providerCostEstimatedMinor)}</Row>
            {line.providerCostReconciledMinor !== undefined && line.providerCostReconciledMinor !== null ? <Row label={t("providerReconciled")}>{m(line.providerCostReconciledMinor)}</Row> : null}
            <Row label={t("contribution")}>{m(line.contributionMinor)}</Row>
            {line.exchangeRate !== undefined && line.exchangeRate !== null ? <Row label={t("exchangeRate")}>{String(line.exchangeRate)}</Row> : null}
          </>
        )}
      </dl>
      {money.rateMissing ? (
        <p className="rounded-xl bg-muted p-3 text-sm" data-testid="report-rate-missing">
          {t("rateMissing", { currency: currencyCode })}
        </p>
      ) : null}
    </div>
  );
}

function Row({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div className="flex flex-wrap justify-between gap-x-3">
      <dt className="text-muted-foreground">{label}</dt>
      <dd className="font-semibold tabular-nums">{children}</dd>
    </div>
  );
}
