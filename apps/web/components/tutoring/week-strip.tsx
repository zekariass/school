"use client";

import { ChevronLeftIcon, ChevronRightIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useCalendarPreference } from "@/components/calendar-preference";
import { Button } from "@/components/ui/button";
import { dayParts } from "@/lib/tutoring/week";
import { cn } from "@/lib/utils";

/**
 * Seven days of one week to choose from, with the previous and next week beside them. A day with nothing to offer is
 * disabled (never hidden, so the week keeps its shape); the chosen day is `aria-pressed`. Days are Gregorian civil dates in
 * the viewer's zone (the panel decides which); the weekday and number are written in the viewer's language.
 */
export function WeekStrip({
  days,
  chosen,
  available,
  canGoBack,
  canGoForward,
  onChoose,
  onBack,
  onForward,
  loading = false,
}: {
  days: readonly string[];
  chosen: string | null;
  /** The days that have something to offer. */
  available: ReadonlySet<string>;
  canGoBack: boolean;
  canGoForward: boolean;
  onChoose: (day: string) => void;
  onBack: () => void;
  onForward: () => void;
  loading?: boolean;
}) {
  const t = useTranslations("tutoring.panel");
  const locale = useLocale();
  const { calendar } = useCalendarPreference();
  return (
    <div className="flex items-center gap-1" data-testid="week-strip">
      <Button type="button" variant="ghost" size="icon" className="size-11 shrink-0" disabled={!canGoBack} onClick={onBack} aria-label={t("previousWeek")}>
        <ChevronLeftIcon className="size-5 rtl:rotate-180" aria-hidden />
      </Button>
      <ul className="grid min-w-0 flex-1 grid-cols-7 gap-0.5" aria-busy={loading}>
        {days.map((day) => {
          const parts = dayParts(day, locale, calendar);
          const on = day === chosen;
          const has = available.has(day);
          return (
            <li key={day} className="flex justify-center">
              <button
                type="button"
                disabled={!has}
                aria-pressed={on}
                aria-label={t("dayLabel", { weekday: parts.weekday, day: parts.number })}
                onClick={() => onChoose(day)}
                className={cn(
                  "flex min-h-11 w-full min-w-9 flex-col items-center justify-center rounded-xl px-0.5 py-1 text-xs transition-colors focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none",
                  on ? "bg-primary text-primary-foreground" : has ? "bg-background hover:bg-muted" : "text-muted-foreground opacity-60",
                )}
              >
                <span aria-hidden>{parts.weekday}</span>
                <span aria-hidden className="text-sm font-bold">
                  {parts.number}
                </span>
              </button>
            </li>
          );
        })}
      </ul>
      <Button type="button" variant="ghost" size="icon" className="size-11 shrink-0" disabled={!canGoForward} onClick={onForward} aria-label={t("nextWeek")}>
        <ChevronRightIcon className="size-5 rtl:rotate-180" aria-hidden />
      </Button>
    </div>
  );
}
