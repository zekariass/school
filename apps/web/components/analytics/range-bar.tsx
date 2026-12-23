"use client";

import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { Button } from "@/components/ui/button";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { DEFAULT_WEEKS, MAX_WEEKS, addWeeks, rangeProblem, recentWeeks, weekOfDate, weekStart } from "@/lib/analytics/weeks";
import { cn } from "@/lib/utils";
import { ChipCheck } from "@/components/ui/chip";

/** How many weeks back the pickers offer (a year; a range itself covers at most `MAX_WEEKS`). */
const PICKABLE_WEEKS = 52;
const PRESETS = [4, DEFAULT_WEEKS, 13, MAX_WEEKS] as const;

/**
 * The range of weeks: quick presets ending with this week, and a first and last week to pick (ISO weeks, at most 26).
 * With nothing chosen the API's default applies (the last eight weeks). `today` is the date in the place's own zone, never
 * the browser's. Reports what to show through `onApply` (a week range, or `null` for the default).
 */
export function RangeBar({
  today,
  from,
  to,
  onApply,
  children,
}: {
  today: string;
  from?: string;
  to?: string;
  onApply: (range: { from: string; to: string } | null) => void;
  /** Further filters (the console's school) shown in the same row. */
  children?: React.ReactNode;
}) {
  const t = useTranslations("analytics");
  const formatDate = useFormatDate();
  const [draftFrom, setDraftFrom] = useState(from ?? "");
  const [draftTo, setDraftTo] = useState(to ?? "");
  const weeks = recentWeeks(today, PICKABLE_WEEKS);
  const thisWeek = weekOfDate(today);

  const problem = draftFrom && draftTo ? rangeProblem(draftFrom, draftTo) : null;
  const canApply = draftFrom !== "" && draftTo !== "" && problem === null && (draftFrom !== from || draftTo !== to);

  const presetRange = (count: number) => ({ from: addWeeks(thisWeek, 1 - count), to: thisWeek });
  const label = (week: string) => `${week} · ${formatDate(weekStart(week))}`;
  const options = (selected: string) => (weeks.includes(selected) || selected === "" ? weeks : [selected, ...weeks]);

  return (
    <form
      className="flex flex-col gap-4 rounded-lg border bg-card p-4"
      aria-label={t("range.label")}
      onSubmit={(e) => {
        e.preventDefault();
        if (canApply) onApply({ from: draftFrom, to: draftTo });
      }}
    >
      <div className="flex flex-wrap items-end gap-4">
        {children}
        <FormField label={t("range.from")} className="min-w-52">
          {({ id }) => (
            <Select value={draftFrom} onValueChange={setDraftFrom}>
              <SelectTrigger id={id} className="w-full" aria-invalid={problem ? true : undefined}>
                <SelectValue placeholder={t("range.default", { count: DEFAULT_WEEKS })} />
              </SelectTrigger>
              <SelectContent>
                {options(draftFrom).map((week) => (
                  <SelectItem key={week} value={week}>
                    {label(week)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
        </FormField>
        <FormField label={t("range.to")} className="min-w-52">
          {({ id }) => (
            <Select value={draftTo} onValueChange={setDraftTo}>
              <SelectTrigger id={id} className="w-full" aria-invalid={problem ? true : undefined}>
                <SelectValue placeholder={t("range.default", { count: DEFAULT_WEEKS })} />
              </SelectTrigger>
              <SelectContent>
                {options(draftTo).map((week) => (
                  <SelectItem key={week} value={week}>
                    {label(week)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
        </FormField>
        <Button type="submit" disabled={!canApply}>
          {t("range.apply")}
        </Button>
        {from && to ? (
          <Button type="button" variant="outline" onClick={() => onApply(null)}>
            {t("range.reset")}
          </Button>
        ) : null}
      </div>
      {problem ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problem === "order" ? t("range.order") : t("range.tooLong", { max: MAX_WEEKS })}
        </p>
      ) : null}
      <div className="flex flex-wrap items-center gap-2" role="group" aria-label={t("range.presets")}>
        {PRESETS.map((count) => {
          const preset = presetRange(count);
          const active = from === preset.from && to === preset.to;
          return (
            <button
              key={count}
              type="button"
              aria-pressed={active}
              onClick={() => onApply(preset)}
              className={cn(
                "inline-flex min-h-11 items-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-semibold outline-none transition-colors focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background",
                active ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed",
              )}
            >
              <ChipCheck selected={active} />
              {t("range.last", { count })}
            </button>
          );
        })}
        <p className="text-sm text-muted-foreground">{from && to ? t("range.showing", { from, to }) : t("range.showingDefault", { count: DEFAULT_WEEKS })}</p>
      </div>
    </form>
  );
}
