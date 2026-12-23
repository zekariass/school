"use client";

import { ChevronLeftIcon, ChevronRightIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useCalendarPreference, useFormatDate } from "@/components/calendar-preference";
import { Button } from "@/components/ui/button";
import { dayParts } from "@/lib/tutoring/week";
import { cn } from "@/lib/utils";

/**
 * Seven days of one week to choose from, under the chosen day and the previous and next week buttons. A day with nothing to offer is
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
  const formatDate = useFormatDate();
  // The chosen day (else the week's first) heads the strip; the week buttons sit beside it so the seven days get the
  // whole width (beside the days they squeezed each day under its own minimum and the buttons overlapped).
  const heading = chosen ?? days[0];
  return (
    <div className="flex flex-col gap-2" data-testid="week-strip">
      <div className="flex items-center justify-between gap-2">
        <p className="min-w-0 truncate text-sm font-semibold" aria-live="polite">
          {heading ? formatDate(heading) : null}
        </p>
        <div className="flex shrink-0 items-center gap-1">
          <Button type="button" variant="ghost" size="icon" className="size-11" disabled={!canGoBack} onClick={onBack} aria-label={t("previousWeek")}>
            <ChevronLeftIcon className="size-5 rtl:rotate-180" aria-hidden />
          </Button>
          <Button type="button" variant="ghost" size="icon" className="size-11" disabled={!canGoForward} onClick={onForward} aria-label={t("nextWeek")}>
            <ChevronRightIcon className="size-5 rtl:rotate-180" aria-hidden />
          </Button>
        </div>
      </div>
      <ul className="grid grid-cols-7 gap-1" aria-busy={loading}>
        {days.map((day) => {
          const parts = dayParts(day, locale, calendar);
          const on = day === chosen;
          const has = available.has(day);
          return (
            <li key={day} className="flex min-w-0 justify-center">
              <button
                type="button"
                disabled={!has}
                aria-pressed={on}
                aria-label={t("dayLabel", { weekday: parts.weekday, day: parts.number })}
                onClick={() => onChoose(day)}
                className={cn(
                  "flex min-h-11 w-full min-w-0 flex-col items-center justify-center rounded-md py-1 text-xs transition-colors focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none",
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
    </div>
  );
}
