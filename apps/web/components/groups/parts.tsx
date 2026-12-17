"use client";

import { useLocale, useTranslations } from "next-intl";
import { useDisplayPlace } from "@/components/display-context";
import { useAmount, useWhen } from "@/components/lessons/hooks";
import { ToneBadge } from "@/components/tutors/shared";
import { dayName } from "@/lib/tutor-directory/view";
import { enrolmentTone, isoDayIn, knownEnrolmentStatus, knownSectionStatus, knownSessionStatus, sectionTone, sessionTone, totalOf } from "@/lib/groups/rules";
import { CHILD_AGE_GROUPS, type AgeGroup, type WeeklyTime } from "@/lib/groups/types";
import { showsTutorZone, zoneLabel } from "@/lib/tutoring/week";

/** The chip of an enrolment's status: the colour follows the tone, the meaning is always in the words. */
export function EnrolmentChip({ status }: { status: string | undefined }) {
  const t = useTranslations("groupClasses.enrolmentStatus");
  const known = knownEnrolmentStatus(status);
  return (
    <ToneBadge tone={enrolmentTone(known)} testId="enrolment-status">
      {t(known)}
    </ToneBadge>
  );
}

export function SectionChip({ status }: { status: string | undefined }) {
  const t = useTranslations("groupClasses.sectionStatus");
  const known = knownSectionStatus(status);
  return (
    <ToneBadge tone={sectionTone(known)} testId="section-status">
      {t(known)}
    </ToneBadge>
  );
}

export function SessionChip({ status }: { status: string | undefined }) {
  const t = useTranslations("groupClasses.sessionStatus");
  const known = knownSessionStatus(status);
  return (
    <ToneBadge tone={sessionTone(known)} testId="session-status">
      {t(known)}
    </ToneBadge>
  );
}

/** Who a class is for in words: "For adults" or the children's age groups ("Primary school, Lower secondary"). */
export function useAgesText(): (groups: readonly AgeGroup[] | undefined) => string {
  const t = useTranslations("tutorDirectory.age");
  const tg = useTranslations("groupClasses.ages");
  return (groups) => {
    const list = groups ?? [];
    if (list.length === 0) return "";
    if (list.every((g) => g === "ADULT")) return tg("adults");
    const children = CHILD_AGE_GROUPS.filter((g) => list.includes(g)).map((g) => t(g));
    return children.length > 0 ? tg("children", { groups: children.join(", ") }) : "";
  };
}

export interface RhythmText {
  /** "Tuesdays" (written in the viewer's language; the weekday is the viewer's: a time that crosses midnight in their zone moves a day). */
  weekday: (time: { firstSessionAt?: string | undefined }) => string;
  /** "16:00 to 16:25" in the viewer's zone. */
  clockRange: (time: { firstSessionAt?: string | undefined }, minutes: number | undefined) => string;
  /** "Tuesdays · 16:00 to 16:25". */
  line: (time: { firstSessionAt?: string | undefined }, minutes: number | undefined) => string;
}

/**
 * A weekly time as the person reads it: the weekday and the clock of the first session **in their own zone** (the person's place,
 * D42; the browser's only before it is known). The class's own zone is named separately where it differs (`ClassZoneNote`).
 */
export function useRhythm(): RhythmText {
  const when = useWhen();
  const t = useTranslations("groupClasses.rhythm");
  const locale = useLocale();
  const weekday = (time: { firstSessionAt?: string | undefined }) => (time.firstSessionAt ? t("weekday", { day: dayName(isoDayIn(time.firstSessionAt, when.zone), locale) }) : "");
  const clockRange = (time: { firstSessionAt?: string | undefined }, minutes: number | undefined) => {
    if (!time.firstSessionAt) return "";
    const start = time.firstSessionAt;
    if (!minutes) return when.clock(start);
    return t("clockRange", { from: when.clock(start), to: when.clock(new Date(Date.parse(start) + minutes * 60_000).toISOString()) });
  };
  return { weekday, clockRange, line: (time, minutes) => [weekday(time), clockRange(time, minutes)].filter(Boolean).join(" · ") };
}

/** The viewer's zone named at the time shown, and the class's own zone only where its clock differs. */
export function ZoneNote({ at, classZone, className }: { at: string | undefined; classZone: string | undefined; className?: string }) {
  const t = useTranslations("groupClasses.rhythm");
  const when = useWhen();
  const locale = useLocale();
  return (
    <p className={className ?? "text-xs text-muted-foreground"} data-testid="group-zone">
      {t("yourZone", { zone: when.zoneName(at) })}
      {at && showsTutorZone(when.zone, classZone, at) && classZone ? ` ${t("classZone", { zone: zoneLabel(classZone, at, locale) })}` : ""}
    </p>
  );
}

/** The person's zone (the page's own `useWhen().zone`, exported for the screens that only need the name). */
export function useViewerZone(): string {
  return useDisplayPlace()?.timeZone ?? Intl.DateTimeFormat().resolvedOptions().timeZone;
}

/** "KES 12.50 per class · KES 50.00 for 4 classes". */
export function usePriceLines() {
  const amount = useAmount();
  const t = useTranslations("groupClasses.price");
  return {
    perSession: (minor: number | undefined, currency: string | undefined) => (minor === undefined ? "" : t("perSession", { amount: amount(minor, currency) })),
    total: (time: Pick<WeeklyTime, "totalMinor" | "pricePerSessionMinor" | "sessionCount" | "currencyCode">) => {
      const total = totalOf(time);
      return total === undefined ? "" : t("total", { amount: amount(total, time.currencyCode), count: time.sessionCount ?? 0 });
    },
  };
}
