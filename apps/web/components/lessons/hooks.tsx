"use client";

import { useLocale, useTranslations } from "next-intl";
import { useCallback, useEffect, useState } from "react";
import { useCalendarPreference } from "@/components/calendar-preference";
import { useDisplayPlace } from "@/components/display-context";
import { ToneBadge } from "@/components/tutors/shared";
import { formatMoney } from "@/lib/fees/money";
import { knownStatus, statusTone } from "@/lib/lessons/rules";
import type { BookingStatus } from "@/lib/lessons/types";
import { dayIn, formatClock, formatDayLong, zoneLabel } from "@/lib/tutoring/week";

/**
 * The clock of a screen that counts: `Date.now()` again every `intervalMs` while `enabled`. `override` is the tests' clock
 * (a static render has no timers) and is returned as is.
 */
export function useNow(intervalMs: number, enabled = true, override?: number): number {
  const [now, setNow] = useState(() => override ?? Date.now());
  useEffect(() => {
    if (override !== undefined || !enabled) return;
    const id = window.setInterval(() => setNow(Date.now()), intervalMs);
    return () => window.clearInterval(id);
  }, [intervalMs, enabled, override]);
  return override ?? now;
}

export interface When {
  /** The zone times are shown in: the person's own place (D42); the browser's only before the place is known. */
  zone: string;
  /** "Saturday, 12 December 2026" in the person's display calendar. */
  day: (instant: string) => string;
  /** "09:00". */
  clock: (instant: string) => string;
  /** "Saturday, 12 December 2026 · 09:00 to 10:00". */
  range: (startsAt: string | undefined, endsAt: string | undefined) => string;
  /** "Africa/Nairobi (GMT+3)" at the time shown, so a time is never ambiguous. */
  zoneName: (at: string | undefined) => string;
}

/** Instants of a lesson as the person reads them: their own zone and calendar, the zone named (never the browser's once the place is known). */
export function useWhen(): When {
  const locale = useLocale();
  const t = useTranslations("lessons.when");
  const { calendar } = useCalendarPreference();
  const zone = useDisplayPlace()?.timeZone ?? Intl.DateTimeFormat().resolvedOptions().timeZone;
  const day = useCallback((instant: string) => formatDayLong(dayIn(instant, zone), locale, calendar), [zone, locale, calendar]);
  const clock = useCallback((instant: string) => formatClock(instant, zone, locale), [zone, locale]);
  const range = useCallback(
    (startsAt: string | undefined, endsAt: string | undefined) => {
      if (!startsAt) return "";
      return endsAt ? t("range", { day: day(startsAt), from: clock(startsAt), to: clock(endsAt) }) : t("start", { day: day(startsAt), from: clock(startsAt) });
    },
    [day, clock, t],
  );
  const zoneName = useCallback((at: string | undefined) => zoneLabel(zone, at ?? new Date(), locale), [zone, locale]);
  return { zone, day, clock, range, zoneName };
}

/** An amount in the person's number style, from the API's minor units and currency; empty when either is missing. */
export function useAmount(): (minor: number | undefined, currency: string | undefined) => string {
  const locale = useLocale();
  return (minor, currency) => (minor === undefined || !currency ? "" : formatMoney(minor, currency, locale));
}

/** The chip of a booking's status: the colour follows the tone, the meaning is always in the words. */
export function StatusChip({ status }: { status: BookingStatus | string | undefined }) {
  const t = useTranslations("lessons.status");
  const known = knownStatus(status);
  return (
    <ToneBadge tone={statusTone(known)} testId="lesson-status">
      {t(known)}
    </ToneBadge>
  );
}
