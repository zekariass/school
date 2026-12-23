"use client";

import { ClipboardCheckIcon, FlagIcon, FolderOpenIcon, SchoolIcon, TargetIcon, UsersIcon, type LucideIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { StatTile, type TileTone } from "@/components/school/stat-tile";
import { formatCount } from "@/lib/analytics/format";
import { nameKey, type ReleaseGateReport } from "@/lib/analytics/shape";
import { summarizeNumbers, type SummaryCount } from "@/lib/analytics/summary";

const TILES: Record<SummaryCount, { icon: LucideIcon; tone: TileTone }> = {
  "teachers.active": { icon: UsersIcon, tone: "grape" },
  "classes.created": { icon: SchoolIcon, tone: "sky" },
  "attendance.rolls.completed": { icon: ClipboardCheckIcon, tone: "meadow" },
  "portfolio.items.submitted": { icon: FolderOpenIcon, tone: "sunshine" },
  "report.backlog": { icon: FlagIcon, tone: "coral" },
};

/** The newest week's key counts as the API stored them, and how many rates meet their proposed target. Nothing is summed. */
export function SummaryTiles({ report }: { report: ReleaseGateReport }) {
  const t = useTranslations("analytics");
  const locale = useLocale();
  const formatDate = useFormatDate();
  const summary = useMemo(() => summarizeNumbers(report), [report]);
  if (!summary) return null;
  const { gates } = summary;

  return (
    <section className="flex flex-col gap-3" aria-labelledby="analytics-summary">
      <div>
        <h2 id="analytics-summary" className="text-lg font-semibold">
          {t("summary.title")}
        </h2>
        <p className="text-sm text-muted-foreground">
          {t("summary.week", { code: summary.code, start: formatDate(summary.weekStart), end: formatDate(summary.weekEnd) })}
        </p>
      </div>
      <ul className="grid list-none grid-cols-1 gap-3 p-0 sm:grid-cols-2 xl:grid-cols-3">
        {summary.counts.map(({ metric, count }) => (
          <li key={metric}>
            <StatTile icon={TILES[metric].icon} tone={TILES[metric].tone} value={formatCount(count, locale)} label={t(`metric.${nameKey(metric)}`)} />
          </li>
        ))}
        {gates.judged > 0 ? (
          <li>
            <StatTile icon={TargetIcon} tone="grape" value={t("summary.ratesValue", { meets: gates.meets, judged: gates.judged })} label={t("summary.ratesLabel")} />
          </li>
        ) : null}
      </ul>
    </section>
  );
}
