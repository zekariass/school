"use client";

import { useQuery } from "@tanstack/react-query";
import { CalendarOffIcon, SaveIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { availabilityRequest, isUnavailable, sameSlots, slotKey, slotSet, toggleDay, togglePeriod } from "@/lib/timetable/generator";
import { hhmm, periodLabel } from "@/lib/timetable/lessons";
import type { Lookups } from "@/lib/timetable/lookups";
import { fetchAvailability, fetchSchedules, setAvailability, TIMETABLE_GC_MS, tk } from "@/lib/timetable/queries";
import { weekdayName } from "@/lib/timetable/week";
import { cn } from "@/lib/utils";

const WEEKDAYS = [1, 2, 3, 4, 5, 6] as const;

/**
 * The periods a teacher cannot teach, which the generator never fills (a part-time teacher, a day of another school). The grid is
 * the default bell schedule's lesson periods against the weekdays; a whole day can be marked at once. Saving replaces the
 * teacher's list. Nothing here is written to storage: it lives in the query cache (memory) and the form's state.
 */
export function AvailabilityPanel({ lookups }: { lookups: Lookups }) {
  const t = useTranslations("school.timetable.generator.availability");
  const locale = useLocale();
  const { school } = useSchool();
  const [teacherId, setTeacherId] = useState("");
  const current = teacherId || lookups.teachers[0]?.id || "";
  const schedules = useQuery({ queryKey: tk.schedules(school.id), queryFn: () => fetchSchedules(school.id), gcTime: TIMETABLE_GC_MS });
  const saved = useQuery({
    queryKey: [...tk.availability(school.id), current],
    queryFn: () => fetchAvailability(school.id, current),
    enabled: current !== "",
    gcTime: TIMETABLE_GC_MS,
  });
  if (lookups.teachers.length === 0) return <EmptyNotice icon={CalendarOffIcon}>{t("noTeachers")}</EmptyNotice>;
  const schedule = schedules.data?.find((s) => s.status === "ACTIVE" && s.defaultSchedule) ?? schedules.data?.find((s) => s.status === "ACTIVE");
  const periods = (schedule?.periods ?? []).filter((p) => p.kind === "LESSON");
  return (
    <div className="flex flex-col gap-4">
      <p className="text-muted-foreground">{t("intro")}</p>
      <SelectField label={t("teacher")} value={current} onChange={setTeacherId} options={lookups.teachers.map((x) => ({ value: x.id, label: x.name }))} className="max-w-sm" />
      {schedules.isPending || saved.isPending ? (
        <LoadingRows rows={3} />
      ) : schedules.isError || saved.isError ? (
        <ErrorNotice
          message={errorMessage(saved.error ?? schedules.error, t("loadFailed"))}
          onRetry={() => {
            void saved.refetch();
            void schedules.refetch();
          }}
        />
      ) : periods.length === 0 ? (
        <EmptyNotice icon={CalendarOffIcon}>{t("noPeriods")}</EmptyNotice>
      ) : (
        // keyed by the teacher and what was saved, so that the editor starts again from the saved list
        <Editor key={`${current}:${JSON.stringify(saved.data[0]?.unavailable ?? [])}`} teacherId={current} periods={periods} initial={slotSet(saved.data[0]?.unavailable ?? [])} locale={locale} />
      )}
    </div>
  );
}

function Editor({
  teacherId,
  periods,
  initial,
  locale,
}: {
  teacherId: string;
  periods: readonly { id: string; periodNo: number; startsAt: string; endsAt: string; labels: Record<string, string> }[];
  initial: ReadonlySet<string>;
  locale: string;
}) {
  const t = useTranslations("school.timetable.generator.availability");
  const { school } = useSchool();
  const [marked, setMarked] = useState<ReadonlySet<string>>(initial);
  const changed = !sameSlots(marked, initial);
  const save = useSubmit({
    mutationFn: async () => setAvailability(school.id, teacherId, availabilityRequest(marked)),
    invalidate: [tk.availability(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
  });
  return (
    <div className="flex flex-col gap-3">
      <div className="overflow-x-auto rounded-2xl border" data-testid="availability-grid">
        <table className="w-full min-w-[34rem] border-collapse text-sm">
          <caption className="sr-only">{t("caption")}</caption>
          <thead>
            <tr className="bg-muted/50">
              <th scope="col" className="w-32 p-2 text-start font-semibold">
                {t("period")}
              </th>
              {WEEKDAYS.map((d) => (
                <th key={d} scope="col" className="p-2 text-start font-semibold">
                  {weekdayName(d, locale)}
                </th>
              ))}
            </tr>
            <tr>
              <th scope="row" className="border-t p-2 text-start font-normal text-muted-foreground">
                {t("wholeDay")}
              </th>
              {WEEKDAYS.map((d) => (
                <td key={d} className="border-t border-s p-1">
                  <Button
                    type="button"
                    variant={marked.has(slotKey(d, null)) ? "default" : "outline"}
                    size="sm"
                    className="min-h-9 w-full"
                    aria-pressed={marked.has(slotKey(d, null))}
                    aria-label={t("toggleDay", { day: weekdayName(d, locale) })}
                    onClick={() => setMarked((m) => toggleDay(m, d))}
                  >
                    {marked.has(slotKey(d, null)) ? t("off") : t("free")}
                  </Button>
                </td>
              ))}
            </tr>
          </thead>
          <tbody>
            {periods.map((p) => (
              <tr key={p.id}>
                <th scope="row" className="border-t p-2 text-start font-semibold">
                  <span className="block">{periodLabel(p.labels, locale) ?? t("periodNo", { n: p.periodNo })}</span>
                  <span className="block text-xs font-normal text-muted-foreground tabular-nums" dir="ltr">
                    {hhmm(p.startsAt)}–{hhmm(p.endsAt)}
                  </span>
                </th>
                {WEEKDAYS.map((d) => {
                  const off = isUnavailable(marked, d, p.periodNo);
                  const wholeDay = marked.has(slotKey(d, null));
                  return (
                    <td key={d} className="border-t border-s p-1">
                      <Button
                        type="button"
                        variant={off ? "default" : "outline"}
                        size="sm"
                        disabled={wholeDay}
                        className={cn("min-h-9 w-full", !off && "text-muted-foreground")}
                        aria-pressed={off}
                        aria-label={t("togglePeriod", { day: weekdayName(d, locale), period: periodLabel(p.labels, locale) ?? t("periodNo", { n: p.periodNo }) })}
                        onClick={() => setMarked((m) => togglePeriod(m, d, p.periodNo))}
                      >
                        {off ? t("off") : t("free")}
                      </Button>
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <Button onClick={() => save.mutate()} disabled={!changed || save.isPending}>
          <SaveIcon className="size-4" aria-hidden />
          {t("save")}
        </Button>
        {marked.size > 0 ? (
          <Button variant="outline" onClick={() => setMarked(new Set())} disabled={save.isPending}>
            {t("clear")}
          </Button>
        ) : null}
        <span className="text-sm text-muted-foreground">{t("count", { count: marked.size })}</span>
      </div>
    </div>
  );
}
