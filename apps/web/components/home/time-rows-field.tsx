"use client";

import { GlobeIcon, PlusIcon, XIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { TIMES_MAX, blankRow, defaultLength, type TimeProblem, type TimeRow } from "@/lib/home/rules";
import { zoneLabel } from "@/lib/tutoring/week";

/**
 * One to five lesson times typed on the person's own wall clock (a date, a start and a length), with the zone named above them
 * (the request form and the tutor's proposal use it). The rows are controlled; a row with neither a date nor a time is unused.
 * The row problems come from `timeProblems` after a submit attempt.
 */
export function TimeRowsField({
  legend,
  hint,
  rows,
  onChange,
  lengths,
  zone,
  today,
  minNoticeHours,
  problems,
  noTimes,
  testId,
}: {
  legend: string;
  hint?: string;
  rows: readonly TimeRow[];
  onChange: (rows: TimeRow[]) => void;
  lengths: readonly number[];
  /** The zone the times are typed in. */
  zone: string;
  /** The civil date "today" in `zone`: the earliest day the date field offers. */
  today: string;
  minNoticeHours?: number | undefined;
  /** One problem per row (null: fine), after a submit attempt; absent before. */
  problems?: readonly (TimeProblem | null)[] | undefined;
  noTimes?: boolean | undefined;
  testId: string;
}) {
  const t = useTranslations("home.form");
  const locale = useLocale();
  // the browser's own date field is always Gregorian: the chosen day is also written in the calendar of the rest of the page
  const formatDate = useFormatDate();
  const setRow = (index: number, patch: Partial<TimeRow>) => onChange(rows.map((row, i) => (i === index ? { ...row, ...patch } : row)));

  return (
    <fieldset className="flex flex-col gap-3" data-testid={testId}>
      <legend className="mb-1 text-sm font-medium">{legend}</legend>
      {hint ? <p className="text-sm text-muted-foreground">{hint}</p> : null}
      <p className="flex items-start gap-1.5 text-sm text-muted-foreground">
        <GlobeIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
        <span data-testid={`${testId}-zone`}>{t("zone", { zone: zoneLabel(zone, new Date(), locale) })}</span>
      </p>
      {minNoticeHours ? <p className="text-sm text-muted-foreground">{t("notice", { hours: minNoticeHours })}</p> : null}
      {rows.map((row, index) => {
        const problem = problems?.[index] ?? null;
        return (
          <div key={index} role="group" aria-label={t("timeRow", { n: index + 1 })} className="flex flex-col gap-2 rounded-2xl border p-3" data-testid={`${testId}-row`}>
            <div className="flex flex-wrap items-end gap-3">
              <FormField label={t("date")} {...(row.date ? { hint: formatDate(row.date) } : {})} className="min-w-40 flex-1">
                {(props) => <Input {...props} type="date" min={today} value={row.date} onChange={(event) => setRow(index, { date: event.target.value })} className="h-11" />}
              </FormField>
              <FormField label={t("start")} className="min-w-32">
                {(props) => <Input {...props} type="time" step={60} value={row.time} onChange={(event) => setRow(index, { time: event.target.value })} className="h-11" />}
              </FormField>
              <FormField label={t("length")} className="min-w-32">
                {(props) => (
                  <Select value={row.minutes ? String(row.minutes) : ""} onValueChange={(value) => setRow(index, { minutes: Number(value) })}>
                    <SelectTrigger {...props} className="w-full">
                      <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                      {lengths.map((minutes) => (
                        <SelectItem key={minutes} value={String(minutes)}>
                          {t("minutes", { minutes })}
                        </SelectItem>
                      ))}
                    </SelectContent>
                  </Select>
                )}
              </FormField>
              {rows.length > 1 ? (
                <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("removeTime", { n: index + 1 })} onClick={() => onChange(rows.filter((_, i) => i !== index))}>
                  <XIcon aria-hidden />
                </Button>
              ) : null}
            </div>
            {problem ? (
              <p role="alert" className="text-sm font-medium text-destructive" data-testid={`${testId}-${problem}`}>
                {t(`timeProblem.${problem}`, { hours: minNoticeHours ?? 0 })}
              </p>
            ) : null}
          </div>
        );
      })}
      {noTimes ? (
        <p role="alert" className="text-sm font-medium text-destructive" data-testid={`${testId}-required`}>
          {t("timesRequired")}
        </p>
      ) : null}
      <Button type="button" variant="outline" className="min-h-11 self-start" disabled={rows.length >= TIMES_MAX} onClick={() => onChange([...rows, blankRow(defaultLength(lengths))])} data-testid={`${testId}-add`}>
        <PlusIcon aria-hidden />
        {t("addTime")}
      </Button>
    </fieldset>
  );
}
