"use client";

import { InboxIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo } from "react";
import { GateCards } from "@/components/analytics/gate-cards";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice } from "@/components/console/states";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { formatCount, formatRatio, formatSeconds } from "@/lib/analytics/format";
import { isKnownDimension, isKnownMetric, isKnownRate, nameKey, shapeReport, type AreaTable, type FigureRow, type RateRow, type ReleaseGateReport, type WeekColumn } from "@/lib/analytics/shape";

const NUMBER_CELL = "text-end tabular-nums";
const ROW_HEAD = "sticky start-0 z-10 min-w-56 max-w-72 bg-card whitespace-normal";

/**
 * The release-gate report as tables, one column per ISO week: the rates first (as the API computed them, with the numbers
 * they come from), then the counts by area. Nothing is derived or filtered here. A week without a row is "–", never zero.
 */
export function ReleaseGateTables({ report, showSchools }: { report: ReleaseGateReport; showSchools: boolean }) {
  const t = useTranslations("analytics");
  const shaped = useMemo(() => shapeReport(report), [report]);

  // The roll time is a proxy (the platform keeps no separate "roll sent" time): say so wherever it is shown.
  const timesRolls =
    shaped.rates.some((r) => r.rate === "attendance.mean_completion_seconds") ||
    shaped.areas.some((a) => a.rows.some((r) => r.metric === "attendance.completion_seconds"));

  if (shaped.weeks.length === 0 || shaped.empty) {
    return <EmptyNotice icon={InboxIcon}>{t("empty")}</EmptyNotice>;
  }

  return (
    <div className="flex flex-col gap-8">
      <GateCards shaped={shaped} />
      {shaped.rates.length > 0 ? (
        <TableSection title={t("rates.title")} hint={t("rates.hint")} headingId="analytics-rates">
          <RatesTable weeks={shaped.weeks} rates={shaped.rates} showSchools={showSchools} labelledBy="analytics-rates" />
        </TableSection>
      ) : null}
      {shaped.areas.map((area) => (
        <TableSection key={area.area} title={t(`areas.${area.area}`)} headingId={`analytics-area-${area.area}`}>
          <FiguresTable weeks={shaped.weeks} area={area} labelledBy={`analytics-area-${area.area}`} />
        </TableSection>
      ))}
      {timesRolls ? <p className="text-sm text-muted-foreground">{t("notes.attendance")}</p> : null}
    </div>
  );
}

function TableSection({ title, hint, headingId, children }: { title: string; hint?: string; headingId: string; children: React.ReactNode }) {
  return (
    <section className="flex flex-col gap-2" aria-labelledby={headingId}>
      <div>
        <h2 id={headingId} className="text-lg font-semibold">
          {title}
        </h2>
        {hint ? <p className="text-sm text-muted-foreground">{hint}</p> : null}
      </div>
      {children}
    </section>
  );
}

/** The scrolling frame of a wide table: reachable and scrollable by keyboard, named by its heading. */
function Scroller({ labelledBy, children }: { labelledBy: string; children: React.ReactNode }) {
  return (
    <div role="region" aria-labelledby={labelledBy} tabIndex={0} className="rounded-2xl border bg-card outline-none focus-visible:ring-[3px] focus-visible:ring-ring/50">
      {children}
    </div>
  );
}

function WeekHeads({ weeks, corner }: { weeks: readonly WeekColumn[]; corner: string }) {
  const t = useTranslations("analytics");
  const formatDate = useFormatDate();
  return (
    <TableHeader>
      <TableRow>
        <TableHead scope="col" className={`${ROW_HEAD} z-20`}>
          {corner}
        </TableHead>
        {weeks.map((w) => (
          <TableHead key={w.weekStart} scope="col" className="text-end">
            <span className="block font-mono text-xs">{w.code}</span>
            <span className="block text-xs font-normal text-muted-foreground">
              <span className="sr-only">{t("week.runs", { start: formatDate(w.weekStart), end: formatDate(w.weekEnd) })}</span>
              <span aria-hidden>{formatDate(w.weekStart)}</span>
            </span>
          </TableHead>
        ))}
      </TableRow>
    </TableHeader>
  );
}

function RatesTable({ weeks, rates, showSchools, labelledBy }: { weeks: readonly WeekColumn[]; rates: readonly RateRow[]; showSchools: boolean; labelledBy: string }) {
  const t = useTranslations("analytics");
  const locale = useLocale();
  const label = (rate: string) => (isKnownRate(rate) ? t(`rate.${nameKey(rate)}`) : rate);
  return (
    <Scroller labelledBy={labelledBy}>
      <Table>
        <WeekHeads weeks={weeks} corner={t("rates.rate")} />
        <TableBody>
          {showSchools ? (
            <TableRow>
              <TableHead scope="row" className={`${ROW_HEAD} font-normal text-muted-foreground`}>
                {t("week.schools")}
              </TableHead>
              {weeks.map((w) => (
                <TableCell key={w.weekStart} className={`${NUMBER_CELL} text-muted-foreground`}>
                  {formatCount(w.schoolsReporting, locale)}
                </TableCell>
              ))}
            </TableRow>
          ) : null}
          {rates.map((row) => (
            <TableRow key={row.rate}>
              <TableHead scope="row" className={`${ROW_HEAD} font-medium`}>
                {label(row.rate)}
              </TableHead>
              {row.cells.map((cell, i) => (
                <TableCell key={weeks[i]!.weekStart} className={NUMBER_CELL}>
                  {cell === null ? (
                    <Missing />
                  ) : cell.value === undefined ? (
                    <>
                      <span aria-hidden>–</span>
                      <span className="block text-xs text-muted-foreground">{t("cell.nothingMeasured")}</span>
                    </>
                  ) : (
                    <>
                      <span className="block font-semibold">{row.type === "RATIO" ? formatRatio(cell.value, locale) : formatSeconds(cell.value, locale)}</span>
                      <span className="block text-xs text-muted-foreground">
                        {row.type === "RATIO"
                          ? t("cell.of", { numerator: formatCount(cell.numerator, locale), denominator: formatCount(cell.denominator, locale) })
                          : t("cell.measured", { count: formatCount(cell.denominator, locale) })}
                      </span>
                    </>
                  )}
                </TableCell>
              ))}
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Scroller>
  );
}

function FiguresTable({ weeks, area, labelledBy }: { weeks: readonly WeekColumn[]; area: AreaTable; labelledBy: string }) {
  const t = useTranslations("analytics");
  return (
    <Scroller labelledBy={labelledBy}>
      <Table>
        <WeekHeads weeks={weeks} corner={t("figures.metric")} />
        <TableBody>
          {area.rows.map((row) => (
            <TableRow key={`${row.metric}/${row.dimension}`}>
              <TableHead scope="row" className={`${ROW_HEAD} font-medium`}>
                <MetricLabel row={row} />
              </TableHead>
              {row.cells.map((cell, i) => (
                <FigureCell key={weeks[i]!.weekStart} cell={cell} hasSum={row.hasSum} />
              ))}
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Scroller>
  );
}

function MetricLabel({ row }: { row: FigureRow }) {
  const t = useTranslations("analytics");
  const name = isKnownMetric(row.metric) ? t(`metric.${nameKey(row.metric)}`) : row.metric;
  const dimension = row.dimension ? (isKnownDimension(row.dimension) ? t(`dimension.${row.dimension}`) : row.dimension) : null;
  return (
    <>
      {name}
      {dimension ? <span className="font-normal text-muted-foreground"> · {dimension}</span> : null}
    </>
  );
}

function FigureCell({ cell, hasSum }: { cell: FigureRow["cells"][number]; hasSum: boolean }) {
  const t = useTranslations("analytics");
  const locale = useLocale();
  return (
    <TableCell className={NUMBER_CELL}>
      {cell === null ? (
        <Missing />
      ) : (
        <>
          <span className="block">{formatCount(cell.count, locale)}</span>
          {hasSum && cell.sum !== undefined ? (
            <span className="block text-xs text-muted-foreground">{t("cell.total", { value: formatSeconds(cell.sum, locale) })}</span>
          ) : null}
        </>
      )}
    </TableCell>
  );
}

/** No figure for that week (the API stored none): an en dash with a spoken reason, never a zero. */
function Missing() {
  const t = useTranslations("analytics");
  return (
    <>
      <span aria-hidden>–</span>
      <span className="sr-only">{t("cell.none")}</span>
    </>
  );
}
