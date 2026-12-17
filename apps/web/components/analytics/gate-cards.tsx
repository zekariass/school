"use client";

import { CircleCheckIcon, CircleDashedIcon, TriangleAlertIcon, type LucideIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo } from "react";
import { StatusPill } from "@/components/analytics/status-pill";
import { Card, CardContent } from "@/components/ui/card";
import { formatRatio, formatSeconds } from "@/lib/analytics/format";
import { buildGateCards, tallyGates, type GateCard, type GateStatus } from "@/lib/analytics/gates";
import { isKnownRate, nameKey, type ShapedReport } from "@/lib/analytics/shape";
import { trendGeometry } from "@/lib/analytics/trend";

const STATUS: Record<GateStatus, { icon: LucideIcon; tone: "good" | "warn" | "quiet" }> = {
  meets: { icon: CircleCheckIcon, tone: "good" },
  below: { icon: TriangleAlertIcon, tone: "warn" },
  none: { icon: CircleDashedIcon, tone: "quiet" },
  untargeted: { icon: CircleDashedIcon, tone: "quiet" },
};

/**
 * One card per rate with its newest value, a verdict against the proposed target (icon and words, never colour alone) and a
 * small trend over the weeks shown. The trend is a picture of what the tables below already say, so it is a labelled image
 * and the tables stay the accessible form of the data. Nothing here animates.
 */
export function GateCards({ shaped }: { shaped: ShapedReport }) {
  const t = useTranslations("analytics.gates");
  const cards = useMemo(() => buildGateCards(shaped), [shaped]);
  const tally = useMemo(() => tallyGates(cards), [cards]);
  if (cards.length === 0) return null;

  return (
    <section className="flex flex-col gap-3" aria-labelledby="analytics-gates">
      <div>
        <h2 id="analytics-gates" className="text-lg font-semibold">
          {t("title")}
        </h2>
        <p className="text-sm text-muted-foreground" role="status">
          {tally.judged > 0 ? t("tally", { meets: tally.meets, judged: tally.judged }) : t("tallyNone")}
        </p>
        <p className="text-sm text-muted-foreground">{t("proposed")}</p>
      </div>
      <ul className="grid list-none grid-cols-1 gap-3 p-0 sm:grid-cols-2 xl:grid-cols-3">
        {cards.map((card) => (
          <li key={card.rate}>
            <GateCardView card={card} />
          </li>
        ))}
      </ul>
    </section>
  );
}

function formatValue(card: GateCard, value: number, locale: string): string {
  return card.type === "RATIO" ? formatRatio(value, locale) : formatSeconds(value, locale);
}

function GateCardView({ card }: { card: GateCard }) {
  const t = useTranslations("analytics");
  const locale = useLocale();
  const { icon, tone } = STATUS[card.status];
  const name = isKnownRate(card.rate) ? t(`rate.${nameKey(card.rate)}`) : card.rate;
  const withValue = card.points.filter((p) => p?.value !== undefined).length;

  return (
    <Card className="h-full shadow-sm">
      <CardContent className="flex h-full flex-col gap-3 px-4 py-4">
        <h3 className="text-sm font-semibold">{name}</h3>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="text-2xl font-extrabold tabular-nums">{card.latest?.value === undefined ? "–" : formatValue(card, card.latest.value, locale)}</span>
          <StatusPill icon={icon} tone={tone}>
            {t(`gates.status.${card.status}`)}
          </StatusPill>
        </div>
        <p className="text-xs text-muted-foreground">
          {card.latest
            ? t("gates.latest", { week: card.latest.code })
            : t("gates.noValue")}
          {card.target ? (
            <>
              {" · "}
              {t(`gates.target.${card.target.direction}`, { value: formatValue(card, card.target.threshold, locale) })}
            </>
          ) : null}
        </p>
        <Trend card={card} label={t("gates.trend", { count: withValue })} />
      </CardContent>
    </Card>
  );
}

const WIDTH = 240;
const HEIGHT = 56;

function Trend({ card, label }: { card: GateCard; label: string }) {
  const values = card.points.map((p) => p?.value ?? null);
  const geometry = trendGeometry({ values, target: card.target?.threshold, ratio: card.type === "RATIO", width: WIDTH, height: HEIGHT, pad: 6 });
  if (geometry.dots.length === 0) return null;
  const last = geometry.dots[geometry.dots.length - 1]!;
  return (
    <svg role="img" aria-label={label} viewBox={`0 0 ${WIDTH} ${HEIGHT}`} className="mt-auto h-14 w-full text-primary">
      <line x1="0" x2={WIDTH} y1={HEIGHT - 6} y2={HEIGHT - 6} className="stroke-border" strokeWidth="1" />
      {geometry.targetY !== undefined ? (
        <line x1="0" x2={WIDTH} y1={geometry.targetY} y2={geometry.targetY} className="stroke-muted-foreground" strokeWidth="1.5" strokeDasharray="4 4" />
      ) : null}
      {geometry.path ? <path d={geometry.path} fill="none" stroke="currentColor" strokeWidth="2" strokeLinejoin="round" strokeLinecap="round" /> : null}
      {geometry.dots.map((d) => (
        <circle key={d.index} cx={d.x} cy={d.y} r={d === last ? 4 : 2.5} fill="currentColor" />
      ))}
    </svg>
  );
}
